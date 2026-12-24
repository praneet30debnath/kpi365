package com.kpi365.users;

import com.kpi365.email.OutboxProcessor;
import com.kpi365.support.RecordingEmailSender;
import com.kpi365.support.TestData;
import com.kpi365.support.Tokens;
import io.agroal.api.AgroalDataSource;
import io.quarkus.agroal.DataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
class UserCsvImportTest {

    static final String HEADER = "name,email,role_title,department,manager_email,is_admin\n";

    @Inject TestData data;
    @Inject RecordingEmailSender recorder;
    @Inject OutboxProcessor processor;
    @Inject @DataSource("migration") AgroalDataSource admin;

    UUID acme, beta, hr;

    @BeforeEach
    void seed() {
        data.deleteAll();
        recorder.clear();
        acme = data.company("Acme");
        beta = data.company("Beta");
        hr = data.user(acme, "hr@acme.com", "password-123", true, null);
        data.user(beta, "bob@beta.com", null, false, null);
    }

    Response upload(byte[] csv) {
        return given().header("Authorization", Tokens.bearer(hr, acme, "hr@acme.com", true))
                .contentType("text/csv").body(csv).post("/api/users/import");
    }

    Response upload(String csv) {
        return upload(csv.getBytes(StandardCharsets.UTF_8));
    }

    long acmeUsers() throws Exception {
        try (Connection c = admin.getConnection();
             ResultSet rs = c.createStatement().executeQuery("select count(*) from app_user where company_id = '" + acme + "'")) {
            rs.next();
            return rs.getLong(1);
        }
    }

    String managerEmailOf(String email) throws Exception {
        try (Connection c = admin.getConnection();
             ResultSet rs = c.createStatement().executeQuery(
                     "select m.email from app_user u left join app_user m on m.id = u.manager_id where u.email = '" + email + "'")) {
            assertTrue(rs.next(), "no user " + email);
            return rs.getString(1);
        }
    }

    @Test
    void import_validFile_createsUsersWithManagers() throws Exception {
        upload(HEADER
                + "Asha,asha@acme.com,Sales Executive,Sales,meera@acme.com,no\n"
                + "Ravi,ravi@acme.com,Sales Executive,Sales,meera@acme.com,\n"
                + "Meera,Meera@Acme.com,Sales Head,Sales,,yes\n")
                .then().statusCode(200).body("created", is(3));
        assertEquals("meera@acme.com", managerEmailOf("asha@acme.com"));
        assertEquals("meera@acme.com", managerEmailOf("ravi@acme.com"));
        assertNull(managerEmailOf("meera@acme.com"));
        processor.processBatch(100);
        assertEquals(1, recorder.sentTo("asha@acme.com").size());
        assertEquals(1, recorder.sentTo("ravi@acme.com").size());
        assertEquals(1, recorder.sentTo("meera@acme.com").size());
    }

    @Test
    void import_excelBomCrlf_succeeds() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF});
        out.write(("Name,Email,Role_Title,Department,Manager_Email,Is_Admin\r\n"
                + "Asha,asha@acme.com,,,hr@acme.com,FALSE\r\n"
                + "\r\n").getBytes(StandardCharsets.UTF_8));
        upload(out.toByteArray()).then().statusCode(200).body("created", is(1));
        assertEquals("hr@acme.com", managerEmailOf("asha@acme.com"));
    }

    @Test
    void import_columnsInAnyOrderAndExtraColumnsIgnored() throws Exception {
        upload("email,notes,name\nasha@acme.com,whatever,Asha\n").then().statusCode(200).body("created", is(1));
    }

    @Test
    void import_managerIsExistingUser() throws Exception {
        upload(HEADER + "Asha,asha@acme.com,,,HR@acme.com,\n").then().statusCode(200);
        assertEquals("hr@acme.com", managerEmailOf("asha@acme.com"));
    }

    @Test
    void import_duplicateEmailInFile_422_nothingCreated() throws Exception {
        upload(HEADER
                + "Asha,asha@acme.com,,,,\n"
                + "Asha Again,ASHA@acme.com,,,,\n")
                .then().statusCode(422)
                .body("code", is("CSV_INVALID"))
                .body("details.find { it.row == 3 }.message", containsString("duplicate email"))
                .body("details.find { it.row == 3 }.column", is("email"));
        assertEquals(1, acmeUsers());
    }

    @Test
    void import_emailAlreadyInCompany_422() throws Exception {
        upload(HEADER + "HR,hr@acme.com,,,,\n").then().statusCode(422)
                .body("details[0].row", is(2)).body("details[0].column", is("email"));
    }

    @Test
    void import_emailInOtherCompany_422() throws Exception {
        upload(HEADER + "Bob,bob@beta.com,,,,\n").then().statusCode(422)
                .body("code", is("CSV_INVALID"))
                .body("details[0].row", is(2))
                .body("details[0].message", not(containsStringIgnoringCase("beta")));
        assertEquals(1, acmeUsers());
    }

    @Test
    void import_unknownManagerEmail_422() {
        upload(HEADER + "Asha,asha@acme.com,,,nobody@acme.com,\n").then().statusCode(422)
                .body("details[0].column", is("manager_email"));
    }

    @Test
    void import_managerFromOtherCompany_422() {
        upload(HEADER + "Asha,asha@acme.com,,,bob@beta.com,\n").then().statusCode(422)
                .body("details[0].column", is("manager_email"));
    }

    @Test
    void import_managerCycleInFile_422() throws Exception {
        upload(HEADER
                + "A,a@acme.com,,,b@acme.com,\n"
                + "B,b@acme.com,,,a@acme.com,\n")
                .then().statusCode(422)
                .body("details.message", hasItem(containsString("loop")));
        assertEquals(1, acmeUsers());
    }

    @Test
    void import_selfManager_422() {
        upload(HEADER + "A,a@acme.com,,,a@acme.com,\n").then().statusCode(422)
                .body("details[0].column", is("manager_email"));
    }

    @Test
    void import_missingEmailColumn_422_CSV_HEADER() {
        upload("name,department\nAsha,Sales\n").then().statusCode(422)
                .body("code", is("CSV_HEADER"))
                .body("message", containsString("email"));
    }

    @Test
    void import_badIsAdminValue_422() {
        upload(HEADER + "Asha,asha@acme.com,,,,maybe\n").then().statusCode(422)
                .body("details[0].column", is("is_admin"))
                .body("details[0].row", is(2));
    }

    @Test
    void import_missingNameAndBadEmail_reportsBoth() {
        upload(HEADER + ",not-an-email,,,,\n").then().statusCode(422)
                .body("details.column", hasItems("name", "email"));
    }

    @Test
    void import_tooManyRows_422() {
        StringBuilder sb = new StringBuilder(HEADER);
        for (int i = 0; i < 2001; i++) sb.append("P").append(i).append(",p").append(i).append("@acme.com,,,,\n");
        upload(sb.toString()).then().statusCode(422).body("code", is("CSV_TOO_LARGE"));
    }

    @Test
    void import_emptyFile_422_CSV_HEADER() {
        upload("").then().statusCode(422).body("code", is("CSV_HEADER"));
    }

    @Test
    void import_writesOneAuditEvent() throws Exception {
        upload(HEADER + "Asha,asha@acme.com,,,,\nRavi,ravi@acme.com,,,,\n").then().statusCode(200);
        try (Connection c = admin.getConnection();
             ResultSet rs = c.createStatement().executeQuery(
                     "select count(*), max(after_json->>'count') from audit_event where action = 'USERS_IMPORTED'")) {
            rs.next();
            assertEquals(1, rs.getInt(1));
            assertEquals("2", rs.getString(2));
        }
    }

    @Test
    void import_nonAdmin_403() {
        UUID emp = data.user(acme, "emp@acme.com", "password-123", false, null);
        given().header("Authorization", Tokens.bearer(emp, acme, "emp@acme.com", false))
                .contentType("text/csv").body(HEADER + "Asha,asha@acme.com,,,,\n")
                .post("/api/users/import").then().statusCode(403);
    }

    // Final review I-6: Windows browsers label .csv files application/vnd.ms-excel
    @Test
    void import_excelContentType_accepted() {
        given().header("Authorization", Tokens.bearer(hr, acme, "hr@acme.com", true))
                .contentType("application/vnd.ms-excel").body((HEADER + "Asha,asha@acme.com,,,,\n").getBytes(StandardCharsets.UTF_8))
                .post("/api/users/import").then().statusCode(200).body("created", is(1));
    }

    // Final review I-2 (CSV path)
    @Test
    void import_emailCaughtOnlyByUniqueIndex_409() throws Exception {
        try (Connection c = admin.getConnection()) {
            c.createStatement().executeUpdate("insert into app_user(company_id, email, name) values ('"
                    + beta + "', 'Dup@Beta.com', 'Dup')");
        }
        upload(HEADER + "Dup,dup@beta.com,,,,\n").then().statusCode(409).body("code", is("EMAIL_IN_USE"));
    }
}
