package com.kpi365.kpi;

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
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

@QuarkusTest
class TemplateResourceTest {

    @Inject TestData data;
    @Inject @DataSource("migration") AgroalDataSource admin;

    UUID acme, beta, hr, betaHr;

    @BeforeEach
    void seed() {
        data.deleteAll();
        acme = data.company("Acme");
        beta = data.company("Beta");
        hr = data.user(acme, "hr@acme.com", "password-123", true, null);
        betaHr = data.user(beta, "hr@beta.com", "password-123", true, null);
    }

    RequestSpecification asAcme() {
        return given().header("Authorization", Tokens.bearer(hr, acme, "hr@acme.com", true)).contentType(ContentType.JSON);
    }

    RequestSpecification asBeta() {
        return given().header("Authorization", Tokens.bearer(betaHr, beta, "hr@beta.com", true)).contentType(ContentType.JSON);
    }

    String create(RequestSpecification as, String name) {
        return as.body(Map.of("name", name, "roleTitle", "Sales Executive", "department", "Sales"))
                .post("/api/templates").then().statusCode(201).extract().path("id");
    }

    int rowVersion(String id) {
        return asAcme().get("/api/templates/" + id).then().statusCode(200).extract().path("rowVersion");
    }

    Response putFields(String id, List<Map<String, Object>> fields) {
        return asAcme().body(Map.of("rowVersion", rowVersion(id), "fields", fields)).put("/api/templates/" + id + "/fields");
    }

    static Map<String, Object> field(String name, String type, int weight) {
        Map<String, Object> f = new HashMap<>();
        f.put("name", name);
        f.put("type", type);
        f.put("weight", weight);
        if (type.equals("NUMERIC")) f.put("unit", "INR");
        return f;
    }

    // ---- Task 3: drafts ----

    @Test
    void create_returnsDraftV1() {
        asAcme().body(Map.of("name", "Sales Executive 2027", "roleTitle", "Sales Executive"))
                .post("/api/templates").then().statusCode(201)
                .body("status", is("DRAFT"))
                .body("versionNo", is(1))
                .body("familyId", not(blankOrNullString()))
                .body("roleTitle", is("Sales Executive"))
                .body("department", nullValue())
                .body("weightTotal", is(0))
                .body("fields", empty());
    }

    @Test
    void create_blankName_400() {
        asAcme().body(Map.of("name", " ")).post("/api/templates").then().statusCode(400)
                .body("code", is("VALIDATION_FAILED"));
    }

    @Test
    void list_onlyOwnCompany() {
        create(asAcme(), "Acme T");
        create(asBeta(), "Beta T");
        asAcme().get("/api/templates").then().statusCode(200).body("name", contains("Acme T"));
    }

    @Test
    void get_otherCompanyTemplate_404() {
        String betaId = create(asBeta(), "Beta T");
        asAcme().get("/api/templates/" + betaId).then().statusCode(404).body("code", is("TEMPLATE_NOT_FOUND"));
    }

    @Test
    void update_renamesAndClearsDepartment() {
        String id = create(asAcme(), "Old");
        Map<String, Object> body = new HashMap<>();
        body.put("name", "New");
        body.put("department", null);
        body.put("rowVersion", rowVersion(id));
        asAcme().body(body).patch("/api/templates/" + id).then().statusCode(200)
                .body("name", is("New"))
                .body("department", nullValue())
                .body("roleTitle", is("Sales Executive"));
    }

    @Test
    void update_staleRowVersion_409() {
        String id = create(asAcme(), "T");
        int v = rowVersion(id);
        asAcme().body(Map.of("name", "A", "rowVersion", v)).patch("/api/templates/" + id).then().statusCode(200);
        asAcme().body(Map.of("name", "B", "rowVersion", v)).patch("/api/templates/" + id).then()
                .statusCode(409).body("code", is("STALE_VERSION"));
    }

    @Test
    void update_missingRowVersion_400() {
        String id = create(asAcme(), "T");
        asAcme().body(Map.of("name", "A")).patch("/api/templates/" + id).then()
                .statusCode(400).body("code", is("VALIDATION_FAILED"));
    }

    @Test
    void delete_draft_204_thenGet404() {
        String id = create(asAcme(), "T");
        asAcme().delete("/api/templates/" + id).then().statusCode(204);
        asAcme().get("/api/templates/" + id).then().statusCode(404);
    }

    @Test
    void nonAdmin_403() {
        UUID emp = data.user(acme, "emp@acme.com", "password-123", false, null);
        String bearer = Tokens.bearer(emp, acme, "emp@acme.com", false);
        given().header("Authorization", bearer).contentType(ContentType.JSON).body(Map.of("name", "X"))
                .post("/api/templates").then().statusCode(403);
        given().header("Authorization", bearer).get("/api/templates").then().statusCode(403);
    }

    @Test
    void create_writesAudit() throws Exception {
        String id = create(asAcme(), "T");
        try (Connection c = admin.getConnection(); ResultSet rs = c.createStatement().executeQuery(
                "select company_id from audit_event where action = 'TEMPLATE_CREATED' and entity_id = '" + id + "'")) {
            rs.next();
            assertEquals(acme.toString(), rs.getString(1));
        }
    }

    // ---- Task 4: fields ----

    @Test
    void replaceFields_savesInOrderWithDefaults() {
        String id = create(asAcme(), "T");
        Map<String, Object> rev = field("Revenue", "NUMERIC", 50);
        putFields(id, List.of(rev, field("Teamwork", "RATING_1_5", 30), field("Training", "YES_NO", 20)))
                .then().statusCode(200)
                .body("weightTotal", is(100))
                .body("fields.name", contains("Revenue", "Teamwork", "Training"))
                .body("fields.position", contains(0, 1, 2))
                .body("fields[0].direction", is("HIGHER_BETTER"))
                .body("fields[0].bands.min5", is(100))
                .body("fields[0].bands.min2", is(50))
                .body("fields[1].bands", nullValue())
                .body("fields[1].unit", nullValue());
    }

    @Test
    void replaceFields_partialWeights_allowedOnDraft() {
        String id = create(asAcme(), "T");
        putFields(id, List.of(field("A", "RATING_1_5", 40), field("B", "RATING_1_5", 30)))
                .then().statusCode(200).body("weightTotal", is(70));
    }

    @Test
    void replaceFields_numericWithoutUnit_400() {
        String id = create(asAcme(), "T");
        Map<String, Object> f = field("Revenue", "NUMERIC", 50);
        f.remove("unit");
        putFields(id, List.of(f)).then().statusCode(400)
                .body("code", is("VALIDATION_FAILED"))
                .body("details[0].index", is(0))
                .body("details[0].field", is("unit"));
    }

    @Test
    void replaceFields_customUnitNeedsLabel_400() {
        String id = create(asAcme(), "T");
        Map<String, Object> f = field("Calls", "NUMERIC", 50);
        f.put("unit", "CUSTOM");
        putFields(id, List.of(f)).then().statusCode(400).body("details[0].field", is("unitLabel"));
        f.put("unitLabel", "calls");
        putFields(id, List.of(f)).then().statusCode(200).body("fields[0].unitLabel", is("calls"));
    }

    @Test
    void replaceFields_ratingWithBands_400() {
        String id = create(asAcme(), "T");
        Map<String, Object> f = field("Teamwork", "RATING_1_5", 50);
        f.put("bands", Map.of("min5", 100, "min4", 90, "min3", 75, "min2", 50));
        putFields(id, List.of(f)).then().statusCode(400).body("details[0].field", is("bands"));
    }

    @Test
    void replaceFields_badBands_400() {
        String id = create(asAcme(), "T");
        Map<String, Object> f = field("Revenue", "NUMERIC", 50);
        f.put("bands", Map.of("min5", 100, "min4", 100, "min3", 75, "min2", 50));
        putFields(id, List.of(f)).then().statusCode(400).body("details[0].field", is("bands"));
    }

    @Test
    void replaceFields_customBandsAndLowerBetter_saved() {
        String id = create(asAcme(), "T");
        Map<String, Object> f = field("Complaints", "NUMERIC", 100);
        f.put("unit", "COUNT");
        f.put("direction", "LOWER_BETTER");
        f.put("bands", Map.of("min5", 120, "min4", 100, "min3", 80, "min2", 60));
        putFields(id, List.of(f)).then().statusCode(200)
                .body("fields[0].direction", is("LOWER_BETTER"))
                .body("fields[0].bands.min4", is(100));
    }

    @Test
    void replaceFields_weightZero_400() {
        String id = create(asAcme(), "T");
        putFields(id, List.of(field("A", "RATING_1_5", 0))).then().statusCode(400)
                .body("details[0].field", is("weight"));
    }

    @Test
    void replaceFields_tooMany_400() {
        String id = create(asAcme(), "T");
        List<Map<String, Object>> many = new java.util.ArrayList<>();
        for (int i = 0; i < 31; i++) many.add(field("F" + i, "RATING_1_5", 1));
        putFields(id, many).then().statusCode(400).body("code", is("VALIDATION_FAILED"));
    }

    @Test
    void replaceFields_reportsAllProblemsAtOnce() {
        String id = create(asAcme(), "T");
        Map<String, Object> noUnit = field("Revenue", "NUMERIC", 50);
        noUnit.remove("unit");
        putFields(id, List.of(field("", "RATING_1_5", 50), noUnit)).then().statusCode(400)
                .body("details", hasSize(2))
                .body("details.index", contains(0, 1));
    }

    @Test
    void replaceFields_replacesPreviousSet() {
        String id = create(asAcme(), "T");
        putFields(id, List.of(field("A", "RATING_1_5", 10), field("B", "RATING_1_5", 10), field("C", "RATING_1_5", 10)))
                .then().statusCode(200);
        putFields(id, List.of(field("Only", "RATING_1_5", 100))).then().statusCode(200)
                .body("fields.name", contains("Only"));
    }

    @Test
    void replaceFields_staleRowVersion_409() {
        String id = create(asAcme(), "T");
        int v = rowVersion(id);
        asAcme().body(Map.of("rowVersion", v, "fields", List.of(field("A", "RATING_1_5", 10)))).put("/api/templates/" + id + "/fields")
                .then().statusCode(200);
        asAcme().body(Map.of("rowVersion", v, "fields", List.of(field("B", "RATING_1_5", 10)))).put("/api/templates/" + id + "/fields")
                .then().statusCode(409).body("code", is("STALE_VERSION"));
    }
}
