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
import java.sql.PreparedStatement;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Two admins at once: while another transaction holds the template row and publishes it, an edit that started
 * from the draft must be refused, never applied to the published template.
 */
@QuarkusTest
class TemplateConcurrencyTest {

    @Inject TestData data;
    @Inject @DataSource("migration") AgroalDataSource admin;

    UUID acme, hr;
    String id;

    @BeforeEach
    void seed() {
        data.deleteAll();
        acme = data.company("Acme");
        hr = data.user(acme, "hr@acme.com", "password-123", true, null);
        id = as().body(Map.of("name", "T", "roleTitle", "Sales")).post("/api/templates").then().statusCode(201)
                .extract().path("id");
        as().body(Map.of("rowVersion", rowVersion(), "fields", List.of(
                        Map.of("name", "F0", "type", "RATING_1_5", "weight", 60),
                        Map.of("name", "F1", "type", "RATING_1_5", "weight", 40))))
                .put("/api/templates/" + id + "/fields").then().statusCode(200);
    }

    RequestSpecification as() {
        return given().header("Authorization", Tokens.bearer(hr, acme, "hr@acme.com", true)).contentType(ContentType.JSON);
    }

    int rowVersion() {
        return as().get("/api/templates/" + id).then().extract().path("rowVersion");
    }

    /** Holds the template row, lets {@code request} start and block, then publishes and commits. */
    Response raceAgainstPublish(Supplier<Response> request) throws Exception {
        try (Connection c = admin.getConnection()) {
            c.setAutoCommit(false);
            try (PreparedStatement lock = c.prepareStatement("select id from kpi_template where id = ? for update")) {
                lock.setObject(1, UUID.fromString(id));
                lock.executeQuery();
            }
            CompletableFuture<Response> pending = CompletableFuture.supplyAsync(request);
            Thread.sleep(1500); // let the request read the draft and reach the row lock
            try (PreparedStatement pub = c.prepareStatement("update kpi_template set status = 'PUBLISHED', "
                    + "published_at = now(), row_version = row_version + 1 where id = ?")) {
                pub.setObject(1, UUID.fromString(id));
                pub.executeUpdate();
            }
            c.commit();
            return pending.get();
        }
    }

    @Test
    void replaceFieldsRacingPublish_isRefused() throws Exception {
        int v = rowVersion();
        Response r = raceAgainstPublish(() -> as()
                .body(Map.of("rowVersion", v, "fields", List.of(Map.of("name", "Sneaky", "type", "RATING_1_5", "weight", 10))))
                .put("/api/templates/" + id + "/fields"));
        assertEquals(409, r.statusCode(), r.asString());
        as().get("/api/templates/" + id).then().body("status", is("PUBLISHED")).body("fields.name", contains("F0", "F1"));
    }

    @Test
    void deleteRacingPublish_is409Not500() throws Exception {
        Response r = raceAgainstPublish(() -> as().delete("/api/templates/" + id));
        assertEquals(409, r.statusCode(), r.asString());
        as().get("/api/templates/" + id).then().statusCode(200).body("fields.name", contains("F0", "F1"));
    }
}
