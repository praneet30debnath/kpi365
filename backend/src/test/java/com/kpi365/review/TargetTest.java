package com.kpi365.review;

import com.kpi365.support.ReviewFixture;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
class TargetTest {

    @Inject ReviewFixture f;

    String cycle;
    UUID review; // emp1's, rated by mgr

    @BeforeEach
    void seed() {
        f.build();
        cycle = f.openCycle();
        review = f.reviewOf(cycle, f.emp1);
    }

    int rowVersion() {
        return f.as(f.hr).get("/api/reviews/" + review).then().extract().path("rowVersion");
    }

    Response setTarget(UUID who, Object target, String reason) {
        Map<String, Object> t = new java.util.HashMap<>();
        t.put("fieldId", f.numericField.toString());
        t.put("target", target);
        Map<String, Object> body = new java.util.HashMap<>();
        body.put("rowVersion", rowVersion());
        body.put("targets", List.of(t));
        if (reason != null) body.put("reason", reason);
        return f.as(who).body(body).put("/api/reviews/" + review + "/targets");
    }

    BigDecimal storedTarget() {
        return (BigDecimal) f.scalar("select target from review_item where review_id = ? and field_id = ?",
                review, f.numericField);
    }

    void lockDatePassed() {
        f.exec("update review_cycle set target_lock_date = current_date - 1, start_date = current_date - 30 "
                + "where id = ?::uuid", cycle);
    }

    @Test
    void rater_setsTargets_beforeLock() {
        setTarget(f.mgr, 1000000, null).then().statusCode(200)
                .body("items.find { it.name == 'Revenue' }.target", is(1000000));
        assertEquals(0, new BigDecimal("1000000").compareTo(storedTarget()));
        assertEquals(1, f.count("select count(*) from audit_event where action = 'TARGETS_SET' and entity_id = ?", review));
        assertEquals(1, f.count("select count(*) from email_outbox where to_address = 'emp1@acme.com'"));
    }

    @Test
    void rater_afterLock_409() {
        lockDatePassed();
        setTarget(f.mgr, 100, null).then().statusCode(409).body("code", is("TARGETS_LOCKED"));
    }

    @Test
    void admin_afterLock_needsReason() {
        lockDatePassed();
        setTarget(f.hr, 100, null).then().statusCode(400).body("code", is("REASON_REQUIRED"));
        setTarget(f.hr, 100, "Territory changed").then().statusCode(200);
        assertEquals(1, f.count("select count(*) from audit_event where action = 'TARGETS_SET' and entity_id = ? "
                + "and after_json->>'reason' = 'Territory changed'", review));
    }

    @Test
    void ratingField_target_400() {
        f.as(f.mgr).body(Map.of("rowVersion", rowVersion(), "targets",
                        List.of(Map.of("fieldId", f.ratingField.toString(), "target", 5))))
                .put("/api/reviews/" + review + "/targets").then().statusCode(400).body("code", is("NOT_NUMERIC_FIELD"));
    }

    @Test
    void badNumbers_400() {
        setTarget(f.mgr, -5, null).then().statusCode(400).body("code", is("INVALID_NUMBER"))
                .body("details[0].fieldId", is(f.numericField.toString()));
        setTarget(f.mgr, 1.23456, null).then().statusCode(400).body("code", is("INVALID_NUMBER"));
        setTarget(f.mgr, new BigDecimal("1e13"), null).then().statusCode(400).body("code", is("INVALID_NUMBER"));
        setTarget(f.mgr, "lots", null).then().statusCode(400).body("code", is("INVALID_NUMBER"));
    }

    @Test
    void targetOfZero_allowedOnlyWhereScoringAllowsIt() {
        // Revenue is higher-is-better, so 0 can never be scored
        setTarget(f.mgr, 0, null).then().statusCode(400).body("code", is("TARGET_NOT_POSITIVE"));
    }

    @Test
    void notDraft_409() {
        f.exec("update review set state = 'IN_APPROVAL' where id = ?", review);
        setTarget(f.mgr, 100, null).then().statusCode(409).body("code", is("INVALID_TRANSITION"));
    }

    @Test
    void employee_seesTargets_andAcknowledges() {
        setTarget(f.mgr, 500, null).then().statusCode(200);
        f.as(f.emp1).get("/api/reviews/" + review).then().statusCode(200)
                .body("items.find { it.name == 'Revenue' }.target", is(500))
                .body("targetsAcknowledgedAt", nullValue());
        f.as(f.emp1).post("/api/reviews/" + review + "/acknowledge-targets").then().statusCode(200)
                .body("targetsAcknowledgedAt", notNullValue());
    }

    @Test
    void acknowledgeTwice_keepsFirstTime() {
        int before = rowVersion();
        f.as(f.emp1).post("/api/reviews/" + review + "/acknowledge-targets").then().statusCode(200);
        // Final review: acknowledging must not make the rater's open form stale
        assertEquals(before, rowVersion());
        Object first = f.scalar("select targets_acknowledged_at from review where id = ?", review);
        f.as(f.emp1).post("/api/reviews/" + review + "/acknowledge-targets").then().statusCode(200);
        assertEquals(first, f.scalar("select targets_acknowledged_at from review where id = ?", review));
        assertNotNull(first);
    }

    @Test
    void acknowledge_byOthers_404() {
        f.as(f.mgr).post("/api/reviews/" + review + "/acknowledge-targets").then().statusCode(404);
    }

    Response importCsv(String csv) {
        return f.as(f.hr).contentType("text/csv").body(csv.getBytes())
                .post("/api/cycles/" + cycle + "/targets/import");
    }

    @Test
    void import_allValid_updates() {
        importCsv("employee_email,field,target\nemp1@acme.com,Revenue,1000\nEMP2@acme.com, revenue ,2000\n")
                .then().statusCode(200).body("updated", is(2));
        assertEquals(0, new BigDecimal("1000").compareTo(storedTarget()));
        assertEquals(0, new BigDecimal("2000").compareTo((BigDecimal) f.scalar(
                "select target from review_item where review_id = ? and field_id = ?",
                f.reviewOf(cycle, f.emp2), f.numericField)));
    }

    @Test
    void import_oneBadRow_writesNothing() {
        importCsv("employee_email,field,target\nemp1@acme.com,Revenue,1000\nemp2@acme.com,Teamwork,5\n"
                + "nobody@acme.com,Revenue,1\nemp2@acme.com,Revenue,abc\n")
                .then().statusCode(422).body("code", is("CSV_INVALID"))
                .body("details.row", contains(3, 4, 5))
                .body("details.find { it.row == 3 }.message", containsString("not a numeric"));
        assertNull(storedTarget());
    }

    @Test
    void import_missingColumn_422() {
        importCsv("email,target\nemp1@acme.com,1\n").then().statusCode(422).body("code", is("CSV_HEADER"));
    }

    @Test
    void nonRater_403() {
        setTarget(f.emp2, 100, null).then().statusCode(403).body("code", is("NOT_YOUR_REVIEW"));
        setTarget(f.boss, 100, null).then().statusCode(403);
    }
}
