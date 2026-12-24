package com.kpi365.auth;

import com.kpi365.support.TestData;
import com.kpi365.users.UserStatus;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
class AuthResourceTest {

    static final String COOKIE = "kpi365_refresh";

    @Inject TestData data;

    UUID acme, asha;

    @BeforeEach
    void seed() {
        data.deleteAll();
        acme = data.company("Acme");
        asha = data.user(acme, "asha@acme.com", "password-123", false, null);
    }

    static Response login(String email, String password) {
        return given().contentType(ContentType.JSON)
                .body(Map.of("email", email, "password", password))
                .when().post("/api/auth/login");
    }

    static Response refresh(String cookie) {
        return given().cookie(COOKIE, cookie).when().post("/api/auth/refresh");
    }

    @Test
    void login_validUser_returnsAccessTokenAndSetsRefreshCookie() {
        Response r = login("asha@acme.com", "password-123");
        r.then().statusCode(200)
                .body("accessToken", not(blankOrNullString()))
                .body("user.email", is("asha@acme.com"))
                .body("user.isAdmin", is(false))
                .body("user.isPlatform", is(false));
        assertNotNull(r.getCookie(COOKIE));
        String setCookie = r.getHeader("Set-Cookie");
        assertTrue(setCookie.contains("HttpOnly"), setCookie);
        assertTrue(setCookie.contains("SameSite=Strict"), setCookie);
        assertTrue(setCookie.contains("Path=/api/auth"), setCookie);
        assertTrue(setCookie.contains("Secure"), setCookie);
    }

    @Test
    void login_wrongPassword_401() {
        login("asha@acme.com", "nope-nope").then().statusCode(401).body("code", is("INVALID_CREDENTIALS"));
    }

    @Test
    void login_unknownEmail_401_sameMessage() {
        String wrongPw = login("asha@acme.com", "nope-nope").then().extract().path("message");
        login("ghost@acme.com", "password-123").then().statusCode(401)
                .body("code", is("INVALID_CREDENTIALS"))
                .body("message", is(wrongPw));
    }

    @Test
    void login_emailCaseAndWhitespaceInsensitive() {
        login("  Asha@Acme.COM ", "password-123").then().statusCode(200).body("user.email", is("asha@acme.com"));
    }

    @Test
    void login_invitedUser_401() {
        data.user(acme, "ravi@acme.com", null, false, null);
        login("ravi@acme.com", "").then().statusCode(401).body("code", is("INVALID_CREDENTIALS"));
        login("ravi@acme.com", "anything-123").then().statusCode(401).body("code", is("INVALID_CREDENTIALS"));
    }

    @Test
    void login_deactivatedUser_401() {
        data.setUserStatus(asha, UserStatus.DEACTIVATED);
        login("asha@acme.com", "password-123").then().statusCode(401).body("code", is("INVALID_CREDENTIALS"));
    }

    @Test
    void login_suspendedCompany_403() {
        data.suspend(acme);
        login("asha@acme.com", "password-123").then().statusCode(403).body("code", is("COMPANY_SUSPENDED"));
    }

    @Test
    void refresh_rotatesToken_oldTokenRejected() {
        String c1 = login("asha@acme.com", "password-123").getCookie(COOKIE);
        Response r = refresh(c1);
        r.then().statusCode(200).body("accessToken", not(blankOrNullString())).body("user.email", is("asha@acme.com"));
        String c2 = r.getCookie(COOKIE);
        assertNotNull(c2);
        assertNotEquals(c1, c2);
        refresh(c1).then().statusCode(401).body("code", is("INVALID_REFRESH"));
        refresh(c2).then().statusCode(200);
    }

    @Test
    void refresh_withoutCookie_401() {
        given().when().post("/api/auth/refresh").then().statusCode(401).body("code", is("INVALID_REFRESH"));
    }

    @Test
    void refresh_suspendedCompany_403() {
        String c1 = login("asha@acme.com", "password-123").getCookie(COOKIE);
        data.suspend(acme);
        refresh(c1).then().statusCode(403).body("code", is("COMPANY_SUSPENDED"));
    }

    @Test
    void refresh_deactivatedUser_401() {
        String c1 = login("asha@acme.com", "password-123").getCookie(COOKIE);
        data.setUserStatus(asha, UserStatus.DEACTIVATED);
        refresh(c1).then().statusCode(401).body("code", is("INVALID_REFRESH"));
    }

    @Test
    void logout_revokesRefresh() {
        String c1 = login("asha@acme.com", "password-123").getCookie(COOKIE);
        Response out = given().cookie(COOKIE, c1).when().post("/api/auth/logout");
        out.then().statusCode(204);
        assertTrue(out.getHeader("Set-Cookie").contains("Max-Age=0"), out.getHeader("Set-Cookie"));
        refresh(c1).then().statusCode(401);
    }

    @Test
    void me_returnsProfile() {
        String token = login("asha@acme.com", "password-123").then().extract().path("accessToken");
        given().header("Authorization", "Bearer " + token).when().get("/api/me")
                .then().statusCode(200)
                .body("id", is(asha.toString()))
                .body("companyId", is(acme.toString()))
                .body("email", is("asha@acme.com"));
    }

    @Test
    void me_withoutToken_401() {
        given().when().get("/api/me").then().statusCode(401);
    }

    @Test
    void platformOwner_login_isPlatform() {
        login("owner@kpi365.test", "owner-pass-123").then().statusCode(200)
                .body("user.isPlatform", is(true))
                .body("user.companyId", nullValue());
    }

    // Final review I-1: bcrypt rejects >72-byte input; must be a normal 401, never a 500
    @Test
    void login_passwordOver72Bytes_401() {
        String longPw = "x".repeat(100);
        login("asha@acme.com", longPw).then().statusCode(401).body("code", is("INVALID_CREDENTIALS"));
        login("ghost@acme.com", longPw).then().statusCode(401).body("code", is("INVALID_CREDENTIALS"));
    }
}
