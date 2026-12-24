package com.kpi365.users;

import com.kpi365.email.OutboxProcessor;
import com.kpi365.support.RecordingEmailSender;
import com.kpi365.support.TestData;
import com.kpi365.support.Tokens;
import io.agroal.api.AgroalDataSource;
import io.quarkus.agroal.DataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.ResultSet;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
class UserResourceTest {

    @Inject TestData data;
    @Inject RecordingEmailSender recorder;
    @Inject OutboxProcessor processor;
    @Inject @DataSource("migration") AgroalDataSource admin;

    UUID acme, beta, hr, bob;

    @BeforeEach
    void seed() {
        data.deleteAll();
        recorder.clear();
        acme = data.company("Acme");
        beta = data.company("Beta");
        hr = data.user(acme, "hr@acme.com", "password-123", true, null);
        bob = data.user(beta, "bob@beta.com", null, false, null);
    }

    RequestSpecification asAdmin() {
        return given().header("Authorization", Tokens.bearer(hr, acme, "hr@acme.com", true)).contentType(ContentType.JSON);
    }

    Response create(String name, String email) {
        return asAdmin().body(Map.of("name", name, "email", email)).post("/api/users");
    }

    int version(UUID id) {
        return asAdmin().get("/api/users/" + id).then().statusCode(200).extract().path("version");
    }

    Response patch(UUID id, Map<String, Object> fields) {
        Map<String, Object> body = new HashMap<>(fields);
        body.putIfAbsent("version", version(id));
        return asAdmin().body(body).patch("/api/users/" + id);
    }

    String scalar(String sql) throws Exception {
        try (Connection c = admin.getConnection(); ResultSet rs = c.createStatement().executeQuery(sql)) {
            rs.next();
            return rs.getString(1);
        }
    }

    @Test
    void create_invitesUser() {
        create("Asha", "Asha@Acme.com").then().statusCode(201)
                .body("email", is("asha@acme.com"))
                .body("status", is("INVITED"))
                .body("isAdmin", is(false))
                .body("directReportCount", is(0));
        processor.processBatch(100);
        assertEquals(1, recorder.sentTo("asha@acme.com").size());
    }

    @Test
    void create_withManagerAndFields() {
        asAdmin().body(Map.of("name", "Asha", "email", "asha@acme.com", "managerId", hr.toString(),
                        "roleTitle", "Sales Executive", "department", "Sales", "isAdmin", true))
                .post("/api/users").then().statusCode(201)
                .body("managerId", is(hr.toString()))
                .body("managerName", is("hr@acme.com"))
                .body("roleTitle", is("Sales Executive"))
                .body("department", is("Sales"))
                .body("isAdmin", is(true));
    }

    @Test
    void create_invalidEmail_400() {
        create("Asha", "not-an-email").then().statusCode(400).body("code", is("VALIDATION_FAILED"));
    }

    @Test
    void create_duplicateEmailDifferentCase_409() {
        create("Asha", "asha@acme.com").then().statusCode(201);
        create("Asha 2", "ASHA@acme.com").then().statusCode(409).body("code", is("EMAIL_IN_USE"));
    }

    @Test
    void create_emailUsedInOtherCompany_409() {
        create("Bob", "bob@beta.com").then().statusCode(409)
                .body("code", is("EMAIL_IN_USE"))
                .body("message", not(containsStringIgnoringCase("beta")));
    }

    @Test
    void list_onlyOwnCompany() {
        create("Asha", "asha@acme.com").then().statusCode(201);
        asAdmin().get("/api/users").then().statusCode(200)
                .body("email", containsInAnyOrder("hr@acme.com", "asha@acme.com"));
        asAdmin().queryParam("status", "INVITED").get("/api/users").then().statusCode(200)
                .body("email", contains("asha@acme.com"));
    }

    @Test
    void get_otherCompanyUser_404() {
        asAdmin().get("/api/users/" + bob).then().statusCode(404).body("code", is("USER_NOT_FOUND"));
    }

    @Test
    void update_managerFromOtherCompany_400() {
        patch(hr, Map.of("managerId", bob.toString())).then().statusCode(400).body("code", is("MANAGER_NOT_FOUND"));
    }

    @Test
    void update_managerSelf_400() {
        patch(hr, Map.of("managerId", hr.toString())).then().statusCode(400).body("code", is("MANAGER_IS_SELF"));
    }

    @Test
    void update_managerCycle_400() {
        UUID a = data.user(acme, "a@acme.com", null, false, null);
        UUID b = data.user(acme, "b@acme.com", null, false, null);
        patch(a, Map.of("managerId", b.toString())).then().statusCode(200).body("managerId", is(b.toString()));
        patch(b, Map.of("managerId", a.toString())).then().statusCode(400).body("code", is("MANAGER_CYCLE"));
        asAdmin().get("/api/users/" + b).then().body("managerId", nullValue());
    }

    @Test
    void update_clearManagerWithNull() {
        UUID a = data.user(acme, "a@acme.com", null, false, hr);
        Map<String, Object> body = new HashMap<>();
        body.put("managerId", null);
        patch(a, body).then().statusCode(200).body("managerId", nullValue());
    }

    @Test
    void update_absentFieldsUnchanged() {
        UUID a = data.user(acme, "a@acme.com", null, false, hr);
        patch(a, Map.of("department", "Ops")).then().statusCode(200)
                .body("department", is("Ops"))
                .body("managerId", is(hr.toString()));
    }

    @Test
    void update_deactivatedManager_400() {
        UUID gone = data.user(acme, "gone@acme.com", null, false, null);
        data.setUserStatus(gone, UserStatus.DEACTIVATED);
        UUID a = data.user(acme, "a@acme.com", null, false, null);
        patch(a, Map.of("managerId", gone.toString())).then().statusCode(400).body("code", is("MANAGER_NOT_FOUND"));
    }

    @Test
    void update_staleVersion_409() {
        UUID a = data.user(acme, "a@acme.com", null, false, null);
        int v = version(a);
        patch(a, Map.of("department", "Ops", "version", v)).then().statusCode(200);
        patch(a, Map.of("department", "Sales", "version", v)).then().statusCode(409).body("code", is("STALE_VERSION"));
    }

    @Test
    void update_missingVersion_400() {
        asAdmin().body(Map.of("department", "Ops")).patch("/api/users/" + hr).then()
                .statusCode(400).body("code", is("VALIDATION_FAILED"));
    }

    @Test
    void update_cannotRemoveOwnAdmin_400() {
        patch(hr, Map.of("isAdmin", false)).then().statusCode(400).body("code", is("CANNOT_DEMOTE_SELF"));
    }

    @Test
    void update_writesAuditWithBeforeAndAfter() throws Exception {
        UUID a = data.user(acme, "a@acme.com", null, false, null);
        patch(a, Map.of("department", "Ops")).then().statusCode(200);
        assertEquals("Ops", scalar("select after_json->>'department' from audit_event where action = 'USER_UPDATED'"));
        assertEquals("true", scalar("select ((before_json ? 'department') and before_json->>'department' is null)::text "
                + "from audit_event where action = 'USER_UPDATED'"));
        assertEquals(acme.toString(), scalar("select company_id from audit_event where action = 'USER_UPDATED'"));
        assertEquals(hr.toString(), scalar("select actor_id from audit_event where action = 'USER_UPDATED'"));
    }

    @Test
    void deactivate_self_400() {
        asAdmin().post("/api/users/" + hr + "/deactivate").then().statusCode(400).body("code", is("CANNOT_DEACTIVATE_SELF"));
    }

    @Test
    void deactivate_otherCompanyUser_404() {
        asAdmin().post("/api/users/" + bob + "/deactivate").then().statusCode(404);
    }

    @Test
    void deactivate_revokesSessions() {
        UUID asha = data.user(acme, "asha@acme.com", "password-123", false, null);
        String cookie = given().contentType(ContentType.JSON)
                .body(Map.of("email", "asha@acme.com", "password", "password-123"))
                .post("/api/auth/login").getCookie("kpi365_refresh");
        asAdmin().post("/api/users/" + asha + "/deactivate").then().statusCode(204);
        given().cookie("kpi365_refresh", cookie).post("/api/auth/refresh").then().statusCode(401);
        asAdmin().get("/api/users/" + asha).then().body("status", is("DEACTIVATED"));
    }

    @Test
    void resendInvite_onlyForInvited() {
        UUID invited = data.user(acme, "inv@acme.com", null, false, null);
        asAdmin().post("/api/users/" + invited + "/resend-invite").then().statusCode(204);
        processor.processBatch(100);
        assertEquals(1, recorder.sentTo("inv@acme.com").size());
        asAdmin().post("/api/users/" + hr + "/resend-invite").then().statusCode(400).body("code", is("NOT_INVITED"));
    }

    @Test
    void nonAdmin_403() {
        UUID emp = data.user(acme, "emp@acme.com", "password-123", false, null);
        String bearer = Tokens.bearer(emp, acme, "emp@acme.com", false);
        given().header("Authorization", bearer).get("/api/users").then().statusCode(403);
        given().header("Authorization", bearer).contentType(ContentType.JSON)
                .body(Map.of("name", "X", "email", "x@acme.com")).post("/api/users").then().statusCode(403);
        given().header("Authorization", bearer).post("/api/users/" + hr + "/deactivate").then().statusCode(403);
    }

    @Test
    void directReportCount_isCorrect() {
        data.user(acme, "r1@acme.com", null, false, hr);
        data.user(acme, "r2@acme.com", "password-123", false, hr);
        UUID gone = data.user(acme, "r3@acme.com", null, false, hr);
        data.setUserStatus(gone, UserStatus.DEACTIVATED);
        asAdmin().get("/api/users/" + hr).then().statusCode(200).body("directReportCount", is(2));
    }

    // Final review I-2: the pre-check can miss (concurrent insert); the unique index must still give 409, not 500
    @Test
    void create_emailCaughtOnlyByUniqueIndex_409() throws Exception {
        try (Connection c = admin.getConnection()) {
            c.createStatement().executeUpdate("insert into app_user(company_id, email, name) values ('"
                    + beta + "', 'Dup@Beta.com', 'Dup')");
        }
        create("Dup", "dup@beta.com").then().statusCode(409).body("code", is("EMAIL_IN_USE"));
    }

    // Final review I-4: a valid access token stops working as soon as the company/user/admin state changes
    @Test
    void suspendedCompany_existingAccessToken_403() {
        data.suspend(acme);
        asAdmin().get("/api/users").then().statusCode(403).body("code", is("COMPANY_SUSPENDED"));
    }

    @Test
    void deactivatedUser_existingAccessToken_401() {
        data.setUserStatus(hr, UserStatus.DEACTIVATED);
        asAdmin().get("/api/users").then().statusCode(401).body("code", is("UNAUTHENTICATED"));
    }

    @Test
    void demotedAdmin_existingAccessToken_403() throws Exception {
        try (Connection c = admin.getConnection()) {
            c.createStatement().executeUpdate("update app_user set is_admin = false where id = '" + hr + "'");
        }
        asAdmin().get("/api/users").then().statusCode(401).body("code", is("SESSION_STALE"));
    }
}
