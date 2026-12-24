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
class TemplatePublishTest {

    @Inject TestData data;

    UUID acme, hr;

    @BeforeEach
    void seed() {
        data.deleteAll();
        acme = data.company("Acme");
        hr = data.user(acme, "hr@acme.com", "password-123", true, null);
    }

    RequestSpecification as() {
        return given().header("Authorization", Tokens.bearer(hr, acme, "hr@acme.com", true)).contentType(ContentType.JSON);
    }

    String create(String name, String role, String dept) {
        Map<String, Object> body = new HashMap<>();
        body.put("name", name);
        body.put("roleTitle", role);
        body.put("department", dept);
        return as().body(body).post("/api/templates").then().statusCode(201).extract().path("id");
    }

    int rowVersion(String id) {
        return as().get("/api/templates/" + id).then().statusCode(200).extract().path("rowVersion");
    }

    void fields(String id, int... weights) {
        List<Map<String, Object>> fs = new java.util.ArrayList<>();
        for (int i = 0; i < weights.length; i++) {
            fs.add(Map.of("name", "F" + i, "type", "RATING_1_5", "weight", weights[i]));
        }
        as().body(Map.of("rowVersion", rowVersion(id), "fields", fs)).put("/api/templates/" + id + "/fields")
                .then().statusCode(200);
    }

    Response publish(String id) {
        return as().body(Map.of("rowVersion", rowVersion(id))).post("/api/templates/" + id + "/publish");
    }

    String ready(String name, String role, String dept) {
        String id = create(name, role, dept);
        fields(id, 60, 40);
        return id;
    }

    @Test
    void publish_validDraft_200() {
        String id = ready("T", "Sales Executive", null);
        publish(id).then().statusCode(200)
                .body("status", is("PUBLISHED"))
                .body("publishedAt", not(blankOrNullString()));
    }

    @Test
    void publish_weightsNot100_400() {
        String id = create("T", "Sales", null);
        fields(id, 40, 30);
        publish(id).then().statusCode(400)
                .body("code", is("NOT_PUBLISHABLE"))
                .body("details[0]", containsString("70"));
    }

    @Test
    void publish_noFields_400() {
        String id = create("T", "Sales", null);
        publish(id).then().statusCode(400).body("code", is("NOT_PUBLISHABLE"))
                .body("details", hasItem(containsString("at least one field")));
    }

    @Test
    void publishedTemplate_isReadOnly() {
        String id = ready("T", "Sales", null);
        publish(id).then().statusCode(200);
        int v = rowVersion(id);
        as().body(Map.of("name", "X", "rowVersion", v)).patch("/api/templates/" + id).then()
                .statusCode(409).body("code", is("NOT_DRAFT"));
        as().body(Map.of("rowVersion", v, "fields", List.of())).put("/api/templates/" + id + "/fields").then()
                .statusCode(409).body("code", is("NOT_DRAFT"));
        as().delete("/api/templates/" + id).then().statusCode(409).body("code", is("NOT_DRAFT"));
    }

    @Test
    void editAfterPublish_409() {
        String id = ready("T", "Sales", null);
        int seenByOtherAdmin = rowVersion(id);
        publish(id).then().statusCode(200);
        as().body(Map.of("rowVersion", seenByOtherAdmin,
                        "fields", List.of(Map.of("name", "Sneaky", "type", "RATING_1_5", "weight", 100))))
                .put("/api/templates/" + id + "/fields").then()
                .statusCode(409).body("code", anyOf(is("NOT_DRAFT"), is("STALE_VERSION")));
        as().get("/api/templates/" + id).then().body("fields.name", contains("F0", "F1"));
    }

    @Test
    void publish_staleRowVersion_409() {
        String id = ready("T", "Sales", null);
        as().body(Map.of("rowVersion", 0)).post("/api/templates/" + id + "/publish").then()
                .statusCode(409).body("code", is("STALE_VERSION"));
    }

    @Test
    void newVersion_copiesFieldsAsDraftV2() {
        String v1 = ready("T", "Sales", "North");
        publish(v1).then().statusCode(200);
        String family = as().get("/api/templates/" + v1).then().extract().path("familyId");
        as().post("/api/templates/" + v1 + "/new-version").then().statusCode(201)
                .body("id", not(is(v1)))
                .body("familyId", is(family))
                .body("versionNo", is(2))
                .body("status", is("DRAFT"))
                .body("roleTitle", is("Sales"))
                .body("department", is("North"))
                .body("fields.name", contains("F0", "F1"))
                .body("fields.weight", contains(60, 40));
    }

    @Test
    void newVersion_twice_409() {
        String v1 = ready("T", "Sales", null);
        publish(v1).then().statusCode(200);
        as().post("/api/templates/" + v1 + "/new-version").then().statusCode(201);
        as().post("/api/templates/" + v1 + "/new-version").then().statusCode(409).body("code", is("DRAFT_EXISTS"));
    }

    @Test
    void newVersion_fromDraft_409() {
        String id = create("T", "Sales", null);
        as().post("/api/templates/" + id + "/new-version").then().statusCode(409).body("code", is("NOT_PUBLISHED"));
    }

    @Test
    void publishV2_archivesV1() {
        String v1 = ready("T", "Sales", null);
        publish(v1).then().statusCode(200);
        String v2 = as().post("/api/templates/" + v1 + "/new-version").then().extract().path("id");
        publish(v2).then().statusCode(200).body("status", is("PUBLISHED"));
        as().get("/api/templates/" + v1).then().body("status", is("ARCHIVED"));
        as().queryParam("status", "PUBLISHED").get("/api/templates").then().body("id", contains(v2));
    }

    @Test
    void publish_sameKeyOtherFamily_409() {
        String a = ready("A", "Sales Executive", null);
        String b = ready("B", "Sales Executive", null);
        publish(a).then().statusCode(200);
        publish(b).then().statusCode(409).body("code", is("TEMPLATE_KEY_CONFLICT"))
                .body("message", containsString("A"));
    }

    @Test
    void publish_sameKeyDifferentCase_409() {
        String a = ready("A", "Sales Executive ", null);
        String b = ready("B", "sales executive", null);
        publish(a).then().statusCode(200);
        publish(b).then().statusCode(409).body("code", is("TEMPLATE_KEY_CONFLICT"));
    }

    @Test
    void archive_publishedOnly() {
        String id = ready("T", "Sales", null);
        as().post("/api/templates/" + id + "/archive").then().statusCode(409).body("code", is("NOT_PUBLISHED"));
        publish(id).then().statusCode(200);
        as().post("/api/templates/" + id + "/archive").then().statusCode(204);
        as().get("/api/templates/" + id).then().body("status", is("ARCHIVED"));
    }
}
