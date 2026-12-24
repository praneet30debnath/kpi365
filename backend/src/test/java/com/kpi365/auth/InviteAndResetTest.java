package com.kpi365.auth;

import com.kpi365.email.OutboxProcessor;
import com.kpi365.support.RecordingEmailSender;
import com.kpi365.support.TestData;
import com.kpi365.tenancy.SystemScoped;
import com.kpi365.users.AppUser;
import io.agroal.api.AgroalDataSource;
import io.quarkus.agroal.DataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
class InviteAndResetTest {

    static final Pattern TOKEN = Pattern.compile("token=([A-Za-z0-9_-]+)");

    @Inject TestData data;
    @Inject RecordingEmailSender recorder;
    @Inject OutboxProcessor processor;
    @Inject InviteHelper invites;
    @Inject @DataSource("migration") AgroalDataSource admin;

    UUID acme, ravi;

    @BeforeEach
    void seed() {
        data.deleteAll();
        recorder.clear();
        acme = data.company("Acme");
        ravi = data.user(acme, "ravi@acme.com", null, false, null);
    }

    String inviteToken() {
        invites.send(ravi);
        processor.processBatch(100);
        return lastToken("ravi@acme.com");
    }

    String lastToken(String email) {
        List<RecordingEmailSender.Sent> sent = recorder.sentTo(email);
        assertFalse(sent.isEmpty(), "no email to " + email);
        Matcher m = TOKEN.matcher(sent.get(sent.size() - 1).body());
        assertTrue(m.find(), "no token in email");
        return m.group(1);
    }

    static Response post(String path, Map<String, String> body) {
        return given().contentType(ContentType.JSON).body(body).when().post("/api/auth/" + path);
    }

    @Test
    void acceptInvite_setsPassword_activates_canLogin() {
        String token = inviteToken();
        RecordingEmailSender.Sent email = recorder.sentTo("ravi@acme.com").get(0);
        assertEquals("You're invited to KPI365", email.subject());
        assertTrue(email.body().contains("http://localhost:5173/accept-invite?token="), email.body());

        Response r = post("accept-invite", Map.of("token", token, "password", "new-password-1"));
        r.then().statusCode(200).body("user.email", is("ravi@acme.com"));
        assertNotNull(r.getCookie("kpi365_refresh"));
        post("login", Map.of("email", "ravi@acme.com", "password", "new-password-1")).then().statusCode(200);
    }

    @Test
    void acceptInvite_reusedToken_400() {
        String token = inviteToken();
        post("accept-invite", Map.of("token", token, "password", "new-password-1")).then().statusCode(200);
        post("accept-invite", Map.of("token", token, "password", "other-password")).then()
                .statusCode(400).body("code", is("INVALID_TOKEN"));
    }

    @Test
    void acceptInvite_expiredToken_400() throws Exception {
        String token = inviteToken();
        try (Connection c = admin.getConnection()) {
            c.createStatement().executeUpdate("update one_time_token set expires_at = now() - interval '1 minute'");
        }
        post("accept-invite", Map.of("token", token, "password", "new-password-1")).then()
                .statusCode(400).body("code", is("INVALID_TOKEN"));
    }

    @Test
    void acceptInvite_shortPassword_400() {
        String token = inviteToken();
        post("accept-invite", Map.of("token", token, "password", "short")).then()
                .statusCode(400).body("code", is("WEAK_PASSWORD"));
        post("accept-invite", Map.of("token", token, "password", "long-enough-1")).then().statusCode(200);
    }

    @Test
    void reissuedInvite_oldTokenInvalid() {
        String first = inviteToken();
        String second = inviteToken();
        assertNotEquals(first, second);
        post("accept-invite", Map.of("token", first, "password", "new-password-1")).then()
                .statusCode(400).body("code", is("INVALID_TOKEN"));
        post("accept-invite", Map.of("token", second, "password", "new-password-1")).then().statusCode(200);
    }

    @Test
    void forgotPassword_unknownEmail_204_noEmail() {
        post("forgot-password", Map.of("email", "ghost@acme.com")).then().statusCode(204);
        processor.processBatch(100);
        assertTrue(recorder.all().isEmpty());
    }

    @Test
    void forgotPassword_invitedUser_204_noEmail() {
        post("forgot-password", Map.of("email", "ravi@acme.com")).then().statusCode(204);
        processor.processBatch(100);
        assertTrue(recorder.all().isEmpty());
    }

    @Test
    void resetPassword_changesPassword_revokesRefreshTokens() {
        data.user(acme, "asha@acme.com", "old-password-1", false, null);
        String oldCookie = post("login", Map.of("email", "asha@acme.com", "password", "old-password-1"))
                .getCookie("kpi365_refresh");

        post("forgot-password", Map.of("email", " Asha@Acme.com ")).then().statusCode(204);
        processor.processBatch(100);
        String body = recorder.sentTo("asha@acme.com").get(0).body();
        assertTrue(body.contains("http://localhost:5173/reset-password?token="), body);
        String token = lastToken("asha@acme.com");

        post("reset-password", Map.of("token", token, "password", "new-password-1")).then().statusCode(204);
        post("login", Map.of("email", "asha@acme.com", "password", "old-password-1")).then().statusCode(401);
        post("login", Map.of("email", "asha@acme.com", "password", "new-password-1")).then().statusCode(200);
        given().cookie("kpi365_refresh", oldCookie).when().post("/api/auth/refresh").then().statusCode(401);
    }

    @Test
    void resetToken_cannotAcceptInvite() {
        data.user(acme, "asha@acme.com", "old-password-1", false, null);
        post("forgot-password", Map.of("email", "asha@acme.com")).then().statusCode(204);
        processor.processBatch(100);
        String resetToken = lastToken("asha@acme.com");
        post("accept-invite", Map.of("token", resetToken, "password", "new-password-1")).then()
                .statusCode(400).body("code", is("INVALID_TOKEN"));
    }

    @ApplicationScoped
    public static class InviteHelper {
        @Inject InviteService inviteService;

        @Transactional
        @SystemScoped
        public void send(UUID userId) {
            inviteService.sendInvite(AppUser.findById(userId));
        }
    }

    // Final review I-1
    @Test
    void acceptInvite_passwordOver72Bytes_400() {
        String token = inviteToken();
        post("accept-invite", Map.of("token", token, "password", "é".repeat(40))).then()
                .statusCode(400).body("code", is("WEAK_PASSWORD"));
    }
}
