package com.kpi365.review;

import com.kpi365.support.ReviewFixture;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;

/** emp1 is rated by mgr and approved by boss then ceo; hr is the Admin. Score 4×60 + 5×40 = 4.40. */
@QuarkusTest
class OutcomeTest {

    @Inject ReviewFixture f;

    String cycle;
    UUID review;

    @BeforeEach
    void seed() {
        f.build();
        cycle = f.openCycle();
        review = f.reviewOf(cycle, f.emp1);
        f.exec("update review_item set target = 100 where review_id = ? and field_id = ?", review, f.numericField);
        rateAndApprove();
    }

    int rowVersion() {
        return ((Number) f.scalar("select row_version from review where id = ?", review)).intValue();
    }

    void rateAndApprove() {
        f.as(f.mgr).body(Map.of("rowVersion", rowVersion(), "items", List.of(
                        Map.of("fieldId", f.ratingField.toString(), "rating", 4),
                        Map.of("fieldId", f.numericField.toString(), "actual", 100))))
                .put("/api/reviews/" + review + "/marks").then().statusCode(200);
        post(f.mgr, "submit", Map.of()).then().statusCode(200);
        post(f.boss, "approve", Map.of()).then().statusCode(200);
        post(f.ceo, "approve", Map.of()).then().statusCode(200).body("state", is("RATED"));
    }

    Response post(UUID who, String action, Map<String, Object> extra) {
        Map<String, Object> body = new HashMap<>(extra);
        body.putIfAbsent("rowVersion", rowVersion());
        return f.as(who).body(body).post("/api/reviews/" + review + "/" + action);
    }

    Response challenge() {
        return post(f.emp1, "challenge", Map.of("reason", "My revenue was 120%, not 100%"));
    }

    @Test
    void accept_final() {
        post(f.mgr, "accept", Map.of()).then().statusCode(403);
        post(f.emp1, "accept", Map.of()).then().statusCode(200).body("state", is("FINAL"));
        assertNotNull(f.scalar("select finalized_at from review where id = ?", review));
        post(f.emp1, "accept", Map.of()).then().statusCode(409).body("code", is("INVALID_TRANSITION"));
    }

    @Test
    void challenge_disputed_skipLevelAndAdminsEmailed() {
        f.exec("delete from email_outbox");
        challenge().then().statusCode(200).body("state", is("DISPUTED"))
                .body("dispute.reason", containsString("120%"))
                .body("dispute.skipLevel.id", is(f.boss.toString()))
                .body("challengeUsed", is(true));
        assertEquals(1, f.count("select count(*) from email_outbox where to_address = 'boss@acme.com'"));
        assertEquals(1, f.count("select count(*) from email_outbox where to_address = 'hr@acme.com'"));
    }

    @Test
    void challenge_reasonRequired_400() {
        post(f.emp1, "challenge", Map.of("reason", " ")).then().statusCode(400);
    }

    @Test
    void challenge_afterDeadline_409() {
        f.exec("update review set challenge_deadline = now() - interval '1 minute' where id = ?", review);
        challenge().then().statusCode(409).body("code", is("CHALLENGE_WINDOW_CLOSED"));
    }

    @Test
    void challengeAgainAfterReopen_allowed() {
        challenge().then().statusCode(200);
        post(f.hr, "dispute/decide", Map.of("outcome", "UPHELD", "comment", "Checked the numbers")).then().statusCode(200);
        post(f.hr, "reopen", Map.of("reason", "New data from finance")).then().statusCode(200);
        rateAndApprove();
        challenge().then().statusCode(200).body("state", is("DISPUTED")).body("round", is(2));
    }

    @Test
    void skipLevelInput_saved() {
        challenge().then().statusCode(200);
        post(f.ceo, "dispute/input", Map.of("comment", "x")).then().statusCode(403);
        f.as(f.boss).body(Map.of("comment", "I agree with the rater")).post("/api/reviews/" + review + "/dispute/input")
                .then().statusCode(200).body("dispute.skipLevelComment", is("I agree with the rater"));
    }

    @Test
    void disputes_listedForAdmin() {
        challenge().then().statusCode(200);
        f.as(f.hr).get("/api/disputes").then().statusCode(200)
                .body("reviewId", contains(review.toString()))
                .body("[0].blocked", is(false))
                .body("[0].employee.id", is(f.emp1.toString()));
        f.as(f.mgr).get("/api/disputes").then().statusCode(403);
    }

    @Test
    void decideUpheld_final_scoreUnchanged() {
        challenge().then().statusCode(200);
        post(f.hr, "dispute/decide", Map.of("outcome", "UPHELD")).then().statusCode(400); // comment required
        post(f.hr, "dispute/decide", Map.of("outcome", "UPHELD", "comment", "Score stands")).then().statusCode(200)
                .body("state", is("FINAL")).body("finalScore", is(4.4f))
                .body("dispute.outcome", is("UPHELD"))
                .body("dispute.decidedBy.id", is(f.hr.toString()));
        assertTrue(f.count("select count(*) from email_outbox where to_address = 'emp1@acme.com'") >= 2);
    }

    @Test
    void decideRevised_recomputesScore() {
        challenge().then().statusCode(200);
        post(f.hr, "dispute/decide", Map.of("outcome", "REVISED", "comment", "Finance confirmed 120%",
                "items", List.of(Map.of("fieldId", f.numericField.toString(), "actual", 120),
                        Map.of("fieldId", f.ratingField.toString(), "rating", 5))))
                .then().statusCode(200).body("state", is("FINAL")).body("finalScore", is(5.0f));
    }

    @Test
    void adminWhoIsApprover_cannotDecide_403() {
        f.makeAdmin(f.boss);
        challenge().then().statusCode(200);
        post(f.boss, "dispute/decide", Map.of("outcome", "UPHELD", "comment", "fine")).then().statusCode(403)
                .body("code", is("CONFLICT_OF_INTEREST"));
    }

    @Test
    void adminDecidingOwnDispute_403() {
        f.makeAdmin(f.emp1);
        challenge().then().statusCode(200);
        post(f.emp1, "dispute/decide", Map.of("outcome", "UPHELD", "comment", "fine")).then().statusCode(403)
                .body("code", is("OWN_REVIEW"));
        f.as(f.emp1).get("/api/disputes").then().statusCode(200).body("", hasSize(0));
    }

    @Test
    void noEligibleAdmin_disputeListedAsBlocked() {
        f.makeAdmin(f.boss); // boss approved this review, so cannot decide it
        f.exec("update app_user set is_admin = false where id = ?", f.hr);
        challenge().then().statusCode(200);
        f.as(f.boss).get("/api/disputes").then().statusCode(200).body("[0].blocked", is(true));
    }

    @Test
    void reopen_backToDraft_employeeSeesNoMarks() {
        post(f.emp1, "accept", Map.of()).then().statusCode(200);
        post(f.hr, "reopen", Map.of("reason", "Wrong target used")).then().statusCode(200)
                .body("state", is("DRAFT")).body("round", is(2)).body("challengeUsed", is(false));
        f.as(f.emp1).get("/api/reviews/" + review).then().statusCode(200)
                .body("finalScore", nullValue())
                .body("items.find { it.name == 'Teamwork' }.rating", nullValue());
        f.as(f.mgr).get("/api/reviews/" + review).then()
                .body("items.find { it.name == 'Teamwork' }.rating", is(4)); // marks kept for the rater
        assertNull(f.scalar("select finalized_at from review where id = ?", review));
    }

    @Test
    void reopen_notFinal_409_andOwn_403() {
        post(f.hr, "reopen", Map.of("reason", "x")).then().statusCode(409).body("code", is("INVALID_TRANSITION"));
        UUID own = f.reviewOf(cycle, f.hr);
        f.exec("update review set state = 'FINAL' where id = ?", own);
        f.as(f.hr).body(Map.of("rowVersion", 0, "reason", "x")).post("/api/reviews/" + own + "/reopen")
                .then().statusCode(403).body("code", is("OWN_REVIEW"));
        post(f.mgr, "reopen", Map.of("reason", "x")).then().statusCode(403);
    }

    @Test
    void reopen_closedCycle_409() {
        f.exec("update review set state = 'FINAL' where cycle_id = ?::uuid", cycle);
        int v = f.as(f.hr).get("/api/cycles/" + cycle).then().extract().path("rowVersion");
        f.as(f.hr).body(Map.of("rowVersion", v)).post("/api/cycles/" + cycle + "/close").then().statusCode(200);
        post(f.hr, "reopen", Map.of("reason", "Late correction")).then().statusCode(409).body("code", is("CYCLE_NOT_OPEN"));
    }

    @Test
    void reopen_reasonRequired_400() {
        post(f.emp1, "accept", Map.of()).then().statusCode(200);
        post(f.hr, "reopen", Map.of()).then().statusCode(400).body("code", is("REASON_REQUIRED"));
    }

    // Final review: a rater who reports to the employee must not make the employee their own skip-level
    @Test
    void challenge_skipLevelNeverTheEmployee() {
        UUID bossReview = f.reviewOf(cycle, f.boss);
        f.exec("update review set rater_id = ?, state = 'RATED', challenge_deadline = now() + interval '7 days' "
                + "where id = ?", f.mgr, bossReview); // mgr reports to boss
        int v = ((Number) f.scalar("select row_version from review where id = ?", bossReview)).intValue();
        f.as(f.boss).body(Map.of("rowVersion", v, "reason", "Unfair")).post("/api/reviews/" + bossReview + "/challenge")
                .then().statusCode(200);
        assertNull(f.scalar("select skip_level_id from dispute where review_id = ?", bossReview));
    }
}
