package com.kpi365.review;

import com.kpi365.support.ReviewFixture;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;

/** approvalLevels 1 here, so emp1's chain is just boss and mgr's chain is just ceo. */
@QuarkusTest
class ReviewLifecycleTest {

    @Inject ReviewFixture f;

    String cycle;

    @BeforeEach
    void seed() {
        f.build();
        cycle = f.openCycle();
        f.exec("update review_cycle set approval_levels = 1 where id = ?::uuid", cycle);
        f.exec("update review_item set target = 100 where field_id = ?", f.numericField);
    }

    int rowVersion(UUID review) {
        return ((Number) f.scalar("select row_version from review where id = ?", review)).intValue();
    }

    void rateAndSubmit(UUID review, UUID rater) {
        f.as(rater).body(Map.of("rowVersion", rowVersion(review), "items", List.of(
                        Map.of("fieldId", f.ratingField.toString(), "rating", 3),
                        Map.of("fieldId", f.numericField.toString(), "actual", 90))))
                .put("/api/reviews/" + review + "/marks").then().statusCode(200);
        f.as(rater).body(Map.of("rowVersion", rowVersion(review))).post("/api/reviews/" + review + "/submit")
                .then().statusCode(200).body("state", is("IN_APPROVAL"));
    }

    void deactivate(UUID user) {
        f.as(f.hr).post("/api/users/" + user + "/deactivate").then().statusCode(anyOf(is(200), is(204)));
    }

    @Test
    void employeeDeactivated_reviewCancelled() {
        UUID r = f.reviewOf(cycle, f.emp2);
        deactivate(f.emp2);
        assertEquals("CANCELLED", f.scalar("select state from review where id = ?", r));
        assertEquals(1, f.count("select count(*) from audit_event where action = 'REVIEW_CANCELLED' and entity_id = ?", r));
    }

    @Test
    void employeeDeactivated_finalReviewKept() {
        UUID r = f.reviewOf(cycle, f.emp2);
        f.exec("update review set state = 'FINAL' where id = ?", r);
        deactivate(f.emp2);
        assertEquals("FINAL", f.scalar("select state from review where id = ?", r));
    }

    @Test
    void approverDeactivated_stepMovesUp() {
        UUID r = f.reviewOf(cycle, f.emp1);
        rateAndSubmit(r, f.mgr);
        f.exec("delete from email_outbox");
        deactivate(f.boss);
        f.as(f.mgr).get("/api/reviews/" + r).then().statusCode(200)
                .body("state", is("IN_APPROVAL"))
                .body("approvals.approver.id", contains(f.ceo.toString()));
        f.as(f.ceo).get("/api/approvals").then().body("id", contains(r.toString()));
        assertEquals(1, f.count("select count(*) from email_outbox where to_address = 'ceo@acme.com'"));
    }

    @Test
    void lastApproverDeactivated_noOneAbove_reviewRated() {
        UUID r = f.reviewOf(cycle, f.mgr); // rated by boss, approved by ceo
        rateAndSubmit(r, f.boss);
        deactivate(f.ceo);
        f.as(f.boss).get("/api/reviews/" + r).then()
                .body("state", is("RATED"))
                .body("approvals.decision", contains("SKIPPED"))
                .body("challengeDeadline", notNullValue());
    }

    @Test
    void raterDeactivated_countsAsNeedsRater() {
        f.as(f.hr).get("/api/cycles/" + cycle + "/overview").then().body("needsRater", is(2));
        deactivate(f.mgr); // rates emp1 and emp2; mgr's own review is cancelled
        f.as(f.hr).get("/api/cycles/" + cycle + "/overview").then().body("needsRater", is(4));
        f.as(f.hr).get("/api/cycles/" + cycle + "/reviews?needsRater=true").then()
                .body("employee.id", hasItems(f.emp1.toString(), f.emp2.toString()));
    }
}
