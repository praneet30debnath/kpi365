package com.kpi365.company;

import com.kpi365.support.TestData;
import com.kpi365.support.Tokens;
import io.agroal.api.AgroalDataSource;
import io.quarkus.agroal.DataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import io.restassured.specification.RequestSpecification;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.ResultSet;
import java.util.Map;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;

@QuarkusTest
class CompanySettingsTest {

    @Inject TestData data;
    @Inject @DataSource("migration") AgroalDataSource admin;

    UUID acme, hr, emp;

    @BeforeEach
    void seed() {
        data.deleteAll();
        acme = data.company("Acme");
        hr = data.user(acme, "hr@acme.com", "password-123", true, null);
        emp = data.user(acme, "emp@acme.com", "password-123", false, hr);
    }

    RequestSpecification as(UUID user, String email, boolean isAdmin) {
        return given().header("Authorization", Tokens.bearer(user, acme, email, isAdmin)).contentType(ContentType.JSON);
    }

    RequestSpecification asAdmin() {
        return as(hr, "hr@acme.com", true);
    }

    @Test
    void get_returnsDefaults() {
        asAdmin().get("/api/company/settings").then().statusCode(200)
                .body("approvalLevels", is(2)).body("challengeWindowDays", is(7));
    }

    @Test
    void patch_updatesAndAudits() throws Exception {
        asAdmin().body(Map.of("approvalLevels", 0)).patch("/api/company/settings").then().statusCode(200)
                .body("approvalLevels", is(0)).body("challengeWindowDays", is(7));
        asAdmin().get("/api/company/settings").then().body("approvalLevels", is(0));
        try (Connection c = admin.getConnection()) {
            ResultSet rs = c.createStatement().executeQuery(
                    "select count(*) from audit_event where action = 'COMPANY_SETTINGS_UPDATED'");
            rs.next();
            assertEquals(1, rs.getInt(1));
        }
    }

    @Test
    void patch_outOfRange_400() {
        asAdmin().body(Map.of("approvalLevels", 4)).patch("/api/company/settings").then().statusCode(400)
                .body("code", is("VALIDATION_FAILED"));
        asAdmin().body(Map.of("challengeWindowDays", 0)).patch("/api/company/settings").then().statusCode(400);
        asAdmin().body(Map.of("challengeWindowDays", 61)).patch("/api/company/settings").then().statusCode(400);
        asAdmin().body(Map.of("approvalLevels", "two")).patch("/api/company/settings").then().statusCode(400);
    }

    @Test
    void nonAdmin_403() {
        as(emp, "emp@acme.com", false).get("/api/company/settings").then().statusCode(403);
        as(emp, "emp@acme.com", false).body(Map.of("approvalLevels", 1)).patch("/api/company/settings")
                .then().statusCode(403);
    }
}
