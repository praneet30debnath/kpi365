package com.kpi365.users;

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
import java.sql.PreparedStatement;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Plan 1 I-5: two manager changes in one company at the same moment must not create a loop. Another transaction
 * sets A's manager to B (holding the company's hierarchy lock, as the app does) while a request sets B's manager to A.
 */
@QuarkusTest
class HierarchyRaceTest {

    @Inject TestData data;
    @Inject @DataSource("migration") AgroalDataSource admin;

    UUID acme, hr, a, b;

    @BeforeEach
    void seed() {
        data.deleteAll();
        acme = data.company("Acme");
        hr = data.user(acme, "hr@acme.com", "password-123", true, null);
        a = data.user(acme, "a@acme.com", "password-123", false, null);
        b = data.user(acme, "b@acme.com", "password-123", false, null);
    }

    @Test
    void concurrentManagerSwap_onlyOneSucceeds() throws Exception {
        var spec = given().header("Authorization", Tokens.bearer(hr, acme, "hr@acme.com", true))
                .contentType(ContentType.JSON);
        int version = spec.get("/api/users/" + b).then().extract().path("version");
        Response r;
        try (Connection c = admin.getConnection()) {
            c.setAutoCommit(false);
            try (PreparedStatement lock = c.prepareStatement(
                    "select pg_advisory_xact_lock(hashtext('hierarchy:' || ?))")) {
                lock.setString(1, acme.toString());
                lock.execute();
            }
            try (PreparedStatement up = c.prepareStatement("update app_user set manager_id = ? where id = ?")) {
                up.setObject(1, b);
                up.setObject(2, a);
                up.executeUpdate();
            }
            CompletableFuture<Response> pending = CompletableFuture.supplyAsync(() -> given()
                    .header("Authorization", Tokens.bearer(hr, acme, "hr@acme.com", true)).contentType(ContentType.JSON)
                    .body(Map.of("version", version, "managerId", a.toString())).patch("/api/users/" + b));
            Thread.sleep(1500);
            c.commit();
            r = pending.get();
        }
        assertEquals(400, r.statusCode(), r.asString());
        assertEquals("MANAGER_CYCLE", r.jsonPath().getString("code"));
    }
}
