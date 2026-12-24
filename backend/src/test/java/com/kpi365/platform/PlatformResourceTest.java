package com.kpi365.platform;

import com.kpi365.email.OutboxProcessor;
import com.kpi365.support.RecordingEmailSender;
import com.kpi365.support.TestData;
import com.kpi365.support.Tokens;
import io.agroal.api.AgroalDataSource;
import io.quarkus.agroal.DataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.ResultSet;
import java.util.Map;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
class PlatformResourceTest {

    @Inject TestData data;
    @Inject RecordingEmailSender recorder;
    @Inject OutboxProcessor processor;
    @Inject @DataSource("migration") AgroalDataSource admin;

    String owner;

    @BeforeEach
    void seed() {
        data.deleteAll();
        recorder.clear();
        String token = given().contentType(ContentType.JSON)
                .body(Map.of("email", "owner@kpi365.test", "password", "owner-pass-123"))
                .post("/api/auth/login").then().statusCode(200).extract().path("accessToken");
        owner = "Bearer " + token;
    }

    Response create(String name, String adminName, String adminEmail) {
        return given().header("Authorization", owner).contentType(ContentType.JSON)
                .body(Map.of("name", name, "adminName", adminName, "adminEmail", adminEmail))
                .post("/api/platform/companies");
    }

    long count(String sql) throws Exception {
        try (Connection c = admin.getConnection(); ResultSet rs = c.createStatement().executeQuery(sql)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    @Test
    void createCompany_createsInvitedAdmin_andSendsInvite() {
        create("Beta", "Ravi", "ravi@beta.io").then().statusCode(201)
                .body("id", not(blankOrNullString()))
                .body("name", is("Beta"))
                .body("status", is("ACTIVE"))
                .body("admin.email", is("ravi@beta.io"))
                .body("admin.status", is("INVITED"));
        processor.processBatch(100);
        assertEquals(1, recorder.sentTo("ravi@beta.io").size());
        assertTrue(recorder.sentTo("ravi@beta.io").get(0).body().contains("accept-invite?token="));
    }

    @Test
    void createCompany_normalizesAdminEmail() {
        create("Beta", "Ravi", " Ravi@Beta.IO ").then().statusCode(201).body("admin.email", is("ravi@beta.io"));
    }

    @Test
    void createCompany_duplicateAdminEmail_409() throws Exception {
        UUID acme = data.company("Acme");
        data.user(acme, "ravi@beta.io", null, false, null);
        create("Beta", "Ravi", "RAVI@beta.io").then().statusCode(409).body("code", is("EMAIL_IN_USE"));
        assertEquals(1, count("select count(*) from company"));
    }

    @Test
    void createCompany_blankName_400() {
        create(" ", "Ravi", "ravi@beta.io").then().statusCode(400).body("code", is("VALIDATION_FAILED"));
    }

    @Test
    void nonPlatformCaller_403() {
        UUID acme = data.company("Acme");
        UUID hr = data.user(acme, "hr@acme.com", "password-123", true, null);
        String bearer = Tokens.bearer(hr, acme, "hr@acme.com", true);
        given().header("Authorization", bearer).contentType(ContentType.JSON)
                .body(Map.of("name", "X", "adminName", "Y", "adminEmail", "y@x.com"))
                .post("/api/platform/companies").then().statusCode(403);
        given().header("Authorization", bearer).get("/api/platform/companies").then().statusCode(403);
        given().header("Authorization", bearer).post("/api/platform/companies/" + acme + "/suspend").then().statusCode(403);
        given().header("Authorization", bearer).post("/api/platform/companies/" + acme + "/reactivate").then().statusCode(403);
        given().header("Authorization", bearer).contentType(ContentType.JSON).body(Map.of("userId", hr.toString()))
                .post("/api/platform/companies/" + acme + "/admins").then().statusCode(403);
    }

    @Test
    void list_returnsCompaniesWithUserCounts() {
        UUID zeta = data.company("Zeta");
        UUID acme = data.company("Acme");
        data.user(acme, "a1@acme.com", null, false, null);
        data.user(acme, "a2@acme.com", null, false, null);
        given().header("Authorization", owner).get("/api/platform/companies").then().statusCode(200)
                .body("name", contains("Acme", "Zeta"))
                .body("[0].userCount", is(2))
                .body("[1].userCount", is(0))
                .body("[1].id", is(zeta.toString()))
                .body("[0].createdAt", not(blankOrNullString()));
    }

    @Test
    void suspend_blocksLogin_reactivate_restores() {
        UUID acme = data.company("Acme");
        data.user(acme, "asha@acme.com", "password-123", false, null);
        Map<String, String> creds = Map.of("email", "asha@acme.com", "password", "password-123");
        String cookie = given().contentType(ContentType.JSON).body(creds).post("/api/auth/login").getCookie("kpi365_refresh");

        given().header("Authorization", owner).post("/api/platform/companies/" + acme + "/suspend").then().statusCode(204);
        given().contentType(ContentType.JSON).body(creds).post("/api/auth/login").then().statusCode(403);

        given().header("Authorization", owner).post("/api/platform/companies/" + acme + "/reactivate").then().statusCode(204);
        given().contentType(ContentType.JSON).body(creds).post("/api/auth/login").then().statusCode(200);
        // the session from before the suspension was revoked
        given().cookie("kpi365_refresh", cookie).post("/api/auth/refresh").then().statusCode(401);
    }

    @Test
    void suspend_unknownCompany_404() {
        given().header("Authorization", owner).post("/api/platform/companies/" + UUID.randomUUID() + "/suspend")
                .then().statusCode(404).body("code", is("COMPANY_NOT_FOUND"));
    }

    @Test
    void grantAdmin_setsFlag() throws Exception {
        UUID acme = data.company("Acme");
        UUID asha = data.user(acme, "asha@acme.com", null, false, null);
        given().header("Authorization", owner).contentType(ContentType.JSON).body(Map.of("userId", asha.toString()))
                .post("/api/platform/companies/" + acme + "/admins").then().statusCode(204);
        assertEquals(1, count("select count(*) from app_user where is_admin and id = '" + asha + "'"));
        assertEquals(1, count("select count(*) from audit_event where action = 'ADMIN_GRANTED'"));
    }

    @Test
    void grantAdmin_userFromOtherCompany_404() {
        UUID acme = data.company("Acme");
        UUID beta = data.company("Beta");
        UUID bob = data.user(beta, "bob@beta.com", null, false, null);
        given().header("Authorization", owner).contentType(ContentType.JSON).body(Map.of("userId", bob.toString()))
                .post("/api/platform/companies/" + acme + "/admins").then().statusCode(404).body("code", is("USER_NOT_FOUND"));
    }

    @Test
    void createCompany_writesAuditEvent() throws Exception {
        String id = create("Beta", "Ravi", "ravi@beta.io").then().statusCode(201).extract().path("id");
        assertEquals(1, count("select count(*) from audit_event where action = 'COMPANY_CREATED' and actor_type = 'PLATFORM'"
                + " and actor_id is not null and entity_id = '" + id + "' and company_id = '" + id + "'"));
    }
}
