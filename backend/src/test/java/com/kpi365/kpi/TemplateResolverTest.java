package com.kpi365.kpi;

import com.kpi365.support.TestData;
import com.kpi365.support.Tokens;
import com.kpi365.users.UserStatus;
import io.agroal.api.AgroalDataSource;
import io.quarkus.agroal.DataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import io.restassured.specification.RequestSpecification;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;

@QuarkusTest
class TemplateResolverTest {

    @Inject TestData data;
    @Inject @DataSource("migration") AgroalDataSource admin;

    UUID acme, hr, asha;

    @BeforeEach
    void seed() throws Exception {
        data.deleteAll();
        acme = data.company("Acme");
        hr = data.user(acme, "hr@acme.com", "password-123", true, null);
        asha = data.user(acme, "asha@acme.com", null, false, null);
        setRole(asha, "Sales Executive", "North");
    }

    RequestSpecification as() {
        return given().header("Authorization", Tokens.bearer(hr, acme, "hr@acme.com", true)).contentType(ContentType.JSON);
    }

    void setRole(UUID user, String role, String dept) throws Exception {
        try (Connection c = admin.getConnection();
             PreparedStatement ps = c.prepareStatement("update app_user set role_title = ?, department = ? where id = ?")) {
            ps.setString(1, role);
            ps.setString(2, dept);
            ps.setObject(3, user);
            ps.executeUpdate();
        }
    }

    int rowVersion(String id) {
        return as().get("/api/templates/" + id).then().extract().path("rowVersion");
    }

    String published(String name, String role, String dept) {
        Map<String, Object> body = new HashMap<>();
        body.put("name", name);
        body.put("roleTitle", role);
        body.put("department", dept);
        String id = as().body(body).post("/api/templates").then().statusCode(201).extract().path("id");
        as().body(Map.of("rowVersion", rowVersion(id),
                        "fields", List.of(Map.of("name", "F", "type", "RATING_1_5", "weight", 100))))
                .put("/api/templates/" + id + "/fields").then().statusCode(200);
        as().body(Map.of("rowVersion", rowVersion(id))).post("/api/templates/" + id + "/publish").then().statusCode(200);
        return id;
    }

    String templateFor(UUID user) {
        List<Map<String, Object>> rows = as().get("/api/templates/coverage").then().statusCode(200).extract().path("$");
        Map<String, Object> row = rows.stream().filter(r -> user.toString().equals(r.get("userId")))
                .findFirst().orElseThrow();
        return (String) row.get("templateId");
    }

    @Test
    void resolve_mostSpecificWins() {
        String both = published("Both", "Sales Executive", "North");
        published("Role", "Sales Executive", null);
        published("Dept", null, "North");
        published("Default", null, null);
        org.junit.jupiter.api.Assertions.assertEquals(both, templateFor(asha));
    }

    @Test
    void resolve_fallsBackInOrder() {
        String both = published("Both", "Sales Executive", "North");
        String role = published("Role", "Sales Executive", null);
        String dept = published("Dept", null, "North");
        String dflt = published("Default", null, null);
        as().post("/api/templates/" + both + "/archive").then().statusCode(204);
        org.junit.jupiter.api.Assertions.assertEquals(role, templateFor(asha));
        as().post("/api/templates/" + role + "/archive").then().statusCode(204);
        org.junit.jupiter.api.Assertions.assertEquals(dept, templateFor(asha));
        as().post("/api/templates/" + dept + "/archive").then().statusCode(204);
        org.junit.jupiter.api.Assertions.assertEquals(dflt, templateFor(asha));
    }

    @Test
    void resolve_noMatch_nullTemplate() {
        published("Ops", "Ops Lead", null);
        org.junit.jupiter.api.Assertions.assertNull(templateFor(asha));
    }

    @Test
    void resolve_ignoresDraftsAndArchived() {
        as().body(Map.of("name", "Draft", "roleTitle", "Sales Executive")).post("/api/templates").then().statusCode(201);
        String archived = published("Old", "Sales Executive", "North");
        as().post("/api/templates/" + archived + "/archive").then().statusCode(204);
        org.junit.jupiter.api.Assertions.assertNull(templateFor(asha));
    }

    @Test
    void resolve_caseAndSpaceInsensitive() throws Exception {
        String t = published("T", "Sales Executive", null);
        setRole(asha, " sales executive ", null);
        org.junit.jupiter.api.Assertions.assertEquals(t, templateFor(asha));
    }

    @Test
    void coverage_listsEveryoneWithTemplateName() {
        published("Sales 2027", "Sales Executive", null);
        as().get("/api/templates/coverage").then().statusCode(200)
                .body("name", contains("asha@acme.com", "hr@acme.com"))
                .body("find { it.name == 'asha@acme.com' }.templateName", is("Sales 2027"))
                .body("find { it.name == 'asha@acme.com' }.roleTitle", is("Sales Executive"))
                .body("find { it.name == 'hr@acme.com' }.templateId", nullValue());
    }

    @Test
    void coverage_excludesDeactivated_andOtherCompanies() {
        UUID gone = data.user(acme, "gone@acme.com", null, false, null);
        data.setUserStatus(gone, UserStatus.DEACTIVATED);
        UUID beta = data.company("Beta");
        data.user(beta, "bob@beta.com", null, false, null);
        as().get("/api/templates/coverage").then().statusCode(200)
                .body("name", not(hasItems("gone@acme.com")))
                .body("name", not(hasItems("bob@beta.com")))
                .body("size()", is(2));
    }
}
