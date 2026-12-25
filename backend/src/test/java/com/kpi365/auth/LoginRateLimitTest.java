package com.kpi365.auth;

import com.kpi365.support.TestData;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.is;

/** Repeated failed sign-ins and reset requests are slowed down per client address and per email. */
@QuarkusTest
@TestProfile(LoginRateLimitTest.SmallLimit.class)
class LoginRateLimitTest {

    public static class SmallLimit implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of("kpi365.auth.max-attempts", "3", "kpi365.auth.window", "PT2S");
        }
    }

    @Inject TestData data;
    @Inject LoginRateLimiter limiter;
    String email;

    @BeforeEach
    void seed() {
        data.deleteAll();
        limiter.reset();
        UUID acme = data.company("Acme");
        email = "asha" + UUID.randomUUID().toString().substring(0, 6) + "@acme.com";
        data.user(acme, email, "right-password", false, null);
    }

    Response login(String who, String password, String ip) {
        return given().contentType(ContentType.JSON).header("X-Forwarded-For", ip)
                .body(Map.of("email", who, "password", password)).post("/api/auth/login");
    }

    @Test
    void login_rateLimitedPerEmailAndIp() {
        for (int i = 0; i < 3; i++) login(email, "wrong", "10.0.0." + i).then().statusCode(401);
        // the email is now locked, whatever address the next try comes from
        login(email, "right-password", "10.0.0.99").then().statusCode(429).body("code", is("TOO_MANY_ATTEMPTS"));
        // three failures from one address lock that address for other emails too
        for (int i = 0; i < 3; i++) login("other" + i + "@acme.com", "wrong", "10.9.9.9").then().statusCode(401);
        login("someone@acme.com", "wrong", "10.9.9.9").then().statusCode(429);
        // everyone else is unaffected
        login("someone@acme.com", "wrong", "10.1.1.1").then().statusCode(401);
    }

    @Test
    void login_successClearsEmailCounter() {
        login(email, "wrong", "10.0.1.1").then().statusCode(401);
        login(email, "wrong", "10.0.1.2").then().statusCode(401);
        login(email, "right-password", "10.0.1.3").then().statusCode(200);
        login(email, "wrong", "10.0.1.4").then().statusCode(401);
        login(email, "wrong", "10.0.1.5").then().statusCode(401);
        login(email, "right-password", "10.0.1.6").then().statusCode(200); // counter restarted after success
    }

    @Test
    void forgotPassword_rateLimited() {
        for (int i = 0; i < 3; i++) {
            given().contentType(ContentType.JSON).header("X-Forwarded-For", "10.2.0." + i)
                    .body(Map.of("email", email)).post("/api/auth/forgot-password").then().statusCode(204);
        }
        given().contentType(ContentType.JSON).header("X-Forwarded-For", "10.2.0.9")
                .body(Map.of("email", email)).post("/api/auth/forgot-password").then().statusCode(429);
    }

    @Test
    void windowExpires_allowsAgain() throws InterruptedException {
        for (int i = 0; i < 3; i++) login(email, "wrong", "10.3.0." + i).then().statusCode(401);
        login(email, "right-password", "10.3.0.9").then().statusCode(429);
        Thread.sleep(2200);
        login(email, "right-password", "10.3.0.9").then().statusCode(200);
    }
}
