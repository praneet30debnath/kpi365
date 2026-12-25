package com.kpi365.review;

import com.kpi365.support.ReviewFixture;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;

/** approvalLevels 2: mgr rates emp1, so the chain is boss, then ceo. */
@QuarkusTest
class ApprovalTest {

    @Inject ReviewFixture f;

    String cycle;
    UUID review;

    @BeforeEach
    void seed() {
        f.build();
        cycle = f.openCycle();
        review = f.reviewOf(cycle, f.emp1);
    }

    int rowVersion() {
        return f.as(f.hr).get("/api/reviews/" + review).then().extract().path("rowVersion");
    }

    void rateFully() {
        f.exec("update review_item set target = 100 where review_id = ? and field_id = ?", review, f.numericField);
        f.as(f.mgr).body(Map.of("rowVersion", rowVersion(), "items", List.of(
                        Map.of("fieldId", f.ratingField.toString(), "rating", 4),
                        Map.of("fieldId", f.numericField.toString(), "actual", 100))))
                .put("/api/reviews/" + review + "/marks").then().statusCode(200);
    }

    Response submit() {
        return f.as(f.mgr).body(Map.of("rowVersion", rowVersion())).post("/api/reviews/" + review + "/submit");
    }

    Response approve(UUID who) {
        return f.as(who).body(Map.of("rowVersion", rowVersion())).post("/api/reviews/" + review + "/approve");
    }

    @Test
    void submit_incomplete_400() {
        f.as(f.mgr).body(Map.of("rowVersion", rowVersion(), "items",
                        List.of(Map.of("fieldId", f.ratingField.toString(), "rating", 4))))
                .put("/api/reviews/" + review + "/marks").then().statusCode(200);
        submit().then().statusCode(400).body("code", is("MARKS_INCOMPLETE"))
                .body("details.fieldId", contains(f.numericField.toString()));
    }

    @Test
    void submit_buildsTwoStepChain() {
        rateFully();
        submit().then().statusCode(200)
                .body("state", is("IN_APPROVAL"))
                .body("finalScore", is(4.4f))
                .body("approvals.approver.id", contains(f.boss.toString(), f.ceo.toString()))
                .body("approvals.decision", contains("PENDING", "PENDING"));
        assertEquals(1, f.count("select count(*) from email_outbox where to_address = 'boss@acme.com'"));
        f.as(f.emp1).get("/api/reviews/" + review).then().body("finalScore", nullValue()).body("approvals", nullValue());
    }

    @Test
    void approvalsInbox_showsOnlyCurrentStep() {
        rateFully();
        submit().then().statusCode(200);
        f.as(f.boss).get("/api/approvals").then().statusCode(200).body("id", contains(review.toString()));
        f.as(f.ceo).get("/api/approvals").then().statusCode(200).body("", hasSize(0));
        approve(f.boss).then().statusCode(200);
        f.as(f.boss).get("/api/approvals").then().body("", hasSize(0));
        f.as(f.ceo).get("/api/approvals").then().body("id", contains(review.toString()));
    }

    @Test
    void approveAll_rated_withDeadline() {
        rateFully();
        submit().then().statusCode(200);
        approve(f.boss).then().statusCode(200).body("state", is("IN_APPROVAL"));
        approve(f.ceo).then().statusCode(200).body("state", is("RATED"));
        Instant rated = Instant.parse(f.as(f.mgr).get("/api/reviews/" + review).then().extract().path("ratedAt"));
        Instant deadline = Instant.parse(f.as(f.mgr).get("/api/reviews/" + review).then().extract().path("challengeDeadline"));
        assertEquals(Duration.ofDays(7), Duration.between(rated, deadline));
        f.as(f.emp1).get("/api/reviews/" + review).then().body("finalScore", is(4.4f));
        assertEquals(1, f.count("select count(*) from email_outbox where to_address = 'emp1@acme.com'"));
    }

    @Test
    void notYourStep_403() {
        rateFully();
        submit().then().statusCode(200);
        approve(f.ceo).then().statusCode(403).body("code", is("NOT_YOUR_STEP"));
        approve(f.emp1).then().statusCode(403);
    }

    @Test
    void sendBack_requiresComment_andResets() {
        rateFully();
        submit().then().statusCode(200);
        f.as(f.boss).body(Map.of("rowVersion", rowVersion())).post("/api/reviews/" + review + "/send-back")
                .then().statusCode(400).body("code", is("COMMENT_REQUIRED"));
        f.as(f.boss).body(Map.of("rowVersion", rowVersion(), "comment", "Revenue looks off"))
                .post("/api/reviews/" + review + "/send-back").then().statusCode(200)
                .body("state", is("DRAFT")).body("round", is(2));
        assertEquals(1, f.count("select count(*) from email_outbox where to_address = 'mgr@acme.com'"));
        submit().then().statusCode(200).body("approvals", hasSize(2)).body("approvals.decision", contains("PENDING", "PENDING"));
        assertEquals(2, f.count("select count(*) from approval_step where review_id = ? and round = 2", review));
    }

    @Test
    void zeroLevels_straightToRated() {
        f.exec("update review_cycle set approval_levels = 0 where id = ?::uuid", cycle);
        rateFully();
        submit().then().statusCode(200).body("state", is("RATED")).body("approvals", hasSize(0));
        // Final review: every transition has an audit row, including the move to RATED
        assertEquals(1, f.count("select count(*) from audit_event where action = 'REVIEW_RATED' and entity_id = ? "
                + "and after_json->>'state' = 'RATED'", review));
    }

    @Test
    void topOfOrg_missingLevelsSkipped() {
        UUID r = f.reviewOf(cycle, f.mgr); // rated by boss; only ceo is above boss
        f.exec("update review_item set target = 100 where review_id = ? and field_id = ?", r, f.numericField);
        int v = f.as(f.boss).get("/api/reviews/" + r).then().extract().path("rowVersion");
        f.as(f.boss).body(Map.of("rowVersion", v, "items", List.of(
                        Map.of("fieldId", f.ratingField.toString(), "rating", 3),
                        Map.of("fieldId", f.numericField.toString(), "actual", 80))))
                .put("/api/reviews/" + r + "/marks").then().statusCode(200);
        v = f.as(f.boss).get("/api/reviews/" + r).then().extract().path("rowVersion");
        f.as(f.boss).body(Map.of("rowVersion", v)).post("/api/reviews/" + r + "/submit").then().statusCode(200)
                .body("approvals.approver.id", contains(f.ceo.toString()));
    }

    @Test
    void approverCannotEditMarks_403() {
        rateFully();
        submit().then().statusCode(200);
        f.as(f.boss).body(Map.of("rowVersion", rowVersion(), "items",
                        List.of(Map.of("fieldId", f.ratingField.toString(), "rating", 1))))
                .put("/api/reviews/" + review + "/marks").then().statusCode(403);
    }

    @Test
    void approveTwice_secondIs409() throws Exception {
        rateFully();
        submit().then().statusCode(200);
        int v = rowVersion();
        CompletableFuture<Response> a = CompletableFuture.supplyAsync(() ->
                f.as(f.boss).body(Map.of("rowVersion", v)).post("/api/reviews/" + review + "/approve"));
        CompletableFuture<Response> b = CompletableFuture.supplyAsync(() ->
                f.as(f.boss).body(Map.of("rowVersion", v)).post("/api/reviews/" + review + "/approve"));
        List<Integer> codes = List.of(a.get().statusCode(), b.get().statusCode());
        assertTrue(codes.contains(200) && codes.contains(409), codes.toString());
        assertEquals(1, f.count("select count(*) from approval_step where review_id = ? and decision = 'APPROVED'", review));
    }
}
