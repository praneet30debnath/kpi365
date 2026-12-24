package com.kpi365.kpi;

import com.kpi365.support.TestData;
import com.kpi365.support.Tokens;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;

@QuarkusTest
class ScorePreviewTest {

    @Inject TestData data;

    UUID acme, hr;
    String templateId;
    Map<String, String> fieldIds = new HashMap<>();

    @BeforeEach
    void seed() {
        data.deleteAll();
        acme = data.company("Acme");
        hr = data.user(acme, "hr@acme.com", "password-123", true, null);
        templateId = as().body(Map.of("name", "Sales 2027", "roleTitle", "Sales")).post("/api/templates")
                .then().statusCode(201).extract().path("id");
        int v = as().get("/api/templates/" + templateId).then().extract().path("rowVersion");
        List<Map<String, Object>> fields = as().body(Map.of("rowVersion", v, "fields", List.of(
                        Map.of("name", "Revenue", "type", "NUMERIC", "unit", "INR", "weight", 50),
                        Map.of("name", "Teamwork", "type", "RATING_1_5", "weight", 30),
                        Map.of("name", "Training", "type", "YES_NO", "weight", 20))))
                .put("/api/templates/" + templateId + "/fields").then().statusCode(200).extract().path("fields");
        fields.forEach(f -> fieldIds.put((String) f.get("name"), (String) f.get("id")));
    }

    RequestSpecification as() {
        return given().header("Authorization", Tokens.bearer(hr, acme, "hr@acme.com", true)).contentType(ContentType.JSON);
    }

    Response preview(Map<String, Object> inputs) {
        return as().body(Map.of("inputs", inputs)).post("/api/templates/" + templateId + "/preview-score");
    }

    Map<String, Object> allInputs(Object actual, Object target) {
        Map<String, Object> in = new HashMap<>();
        in.put(fieldIds.get("Revenue"), Map.of("actual", actual, "target", target));
        in.put(fieldIds.get("Teamwork"), Map.of("rating", 4));
        in.put(fieldIds.get("Training"), Map.of("yes", true));
        return in;
    }

    @Test
    void preview_mixedTemplate() {
        preview(allInputs(850000, 1000000)).then().statusCode(200)
                .body("finalScore", is(3.70f))
                .body("fields.find { it.name == 'Revenue' }.score", is(3))
                .body("fields.find { it.name == 'Revenue' }.achievementPercent", is(85))
                .body("fields.find { it.name == 'Teamwork' }.score", is(4))
                .body("fields.find { it.name == 'Teamwork' }.achievementPercent", nullValue())
                .body("fields.find { it.name == 'Training' }.score", is(5));
    }

    @Test
    void preview_lowerBetterZero() {
        int v = as().get("/api/templates/" + templateId).then().extract().path("rowVersion");
        List<Map<String, Object>> fields = as().body(Map.of("rowVersion", v, "fields", List.of(
                        Map.of("name", "Complaints", "type", "NUMERIC", "unit", "COUNT", "direction", "LOWER_BETTER",
                                "weight", 100))))
                .put("/api/templates/" + templateId + "/fields").then().statusCode(200).extract().path("fields");
        String id = (String) fields.get(0).get("id");
        preview(Map.of(id, Map.of("actual", 0, "target", 5))).then().statusCode(200)
                .body("fields[0].score", is(5))
                .body("finalScore", is(5.00f));
    }

    @Test
    void preview_zeroTarget_400() {
        preview(allInputs(5, 0)).then().statusCode(400)
                .body("code", is("TARGET_NOT_POSITIVE"))
                .body("details[0].fieldId", is(fieldIds.get("Revenue")));
    }

    @Test
    void preview_missingInput_400() {
        Map<String, Object> in = allInputs(1, 1);
        in.remove(fieldIds.get("Teamwork"));
        preview(in).then().statusCode(400)
                .body("code", is("INPUT_MISSING"))
                .body("message", containsString("Teamwork"));
    }

    @Test
    void preview_weightsNot100_400() {
        int v = as().get("/api/templates/" + templateId).then().extract().path("rowVersion");
        as().body(Map.of("rowVersion", v, "fields", List.of(Map.of("name", "A", "type", "RATING_1_5", "weight", 40))))
                .put("/api/templates/" + templateId + "/fields").then().statusCode(200);
        preview(Map.of()).then().statusCode(400).body("code", is("NOT_PUBLISHABLE"));
    }

    @Test
    void preview_otherCompany_404() {
        UUID beta = data.company("Beta");
        UUID betaHr = data.user(beta, "hr@beta.com", "password-123", true, null);
        given().header("Authorization", Tokens.bearer(betaHr, beta, "hr@beta.com", true)).contentType(ContentType.JSON)
                .body(Map.of("inputs", allInputs(1, 1)))
                .post("/api/templates/" + templateId + "/preview-score").then().statusCode(404);
    }
}
