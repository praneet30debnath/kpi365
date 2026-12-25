package com.kpi365.review;

import com.kpi365.support.ReviewFixture;
import io.agroal.api.AgroalDataSource;
import io.quarkus.agroal.DataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.response.Response;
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

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Races between two people acting at once. Another transaction holds a row lock, makes its change and commits
 * while the request under test is waiting for that lock.
 */
@QuarkusTest
class ReviewRaceTest {

    @Inject ReviewFixture f;
    @Inject @DataSource("migration") AgroalDataSource admin;

    String cycle;
    UUID review; // emp1's: rater mgr, approvers boss then ceo

    @BeforeEach
    void seed() {
        f.build();
        cycle = f.openCycle();
        review = f.reviewOf(cycle, f.emp1);
    }

    int rowVersion() {
        return ((Number) f.scalar("select row_version from review where id = ?", review)).intValue();
    }

    Response whileLocked(String lockSql, UUID lockId, String changeSql, UUID changeId, Supplier<Response> request)
            throws Exception {
        try (Connection c = admin.getConnection()) {
            c.setAutoCommit(false);
            try (PreparedStatement lock = c.prepareStatement(lockSql)) {
                lock.setObject(1, lockId);
                lock.executeQuery();
            }
            CompletableFuture<Response> pending = CompletableFuture.supplyAsync(request);
            Thread.sleep(1500); // let the request read what it reads first and reach the lock
            try (PreparedStatement change = c.prepareStatement(changeSql)) {
                change.setObject(1, changeId);
                change.executeUpdate();
            }
            c.commit();
            return pending.get();
        }
    }

    // Final review I-1: an approval made while the approver is being deactivated must not be undone
    @Test
    void approvalDuringDeactivation_isKept() throws Exception {
        f.exec("update review_item set target = 100 where review_id = ? and field_id = ?", review, f.numericField);
        f.as(f.mgr).body(Map.of("rowVersion", rowVersion(), "items", List.of(
                        Map.of("fieldId", f.ratingField.toString(), "rating", 4),
                        Map.of("fieldId", f.numericField.toString(), "actual", 100))))
                .put("/api/reviews/" + review + "/marks").then().statusCode(200);
        f.as(f.mgr).body(Map.of("rowVersion", rowVersion())).post("/api/reviews/" + review + "/submit")
                .then().statusCode(200);

        Response r = whileLocked("select id from review where id = ? for update", review,
                "update approval_step set decision = 'APPROVED', decided_at = now() where review_id = ? and seq = 1",
                review, () -> f.as(f.hr).post("/api/users/" + f.boss + "/deactivate"));
        assertEquals(204, r.statusCode(), r.asString());
        assertEquals("APPROVED", f.scalar("select decision from approval_step where review_id = ? and seq = 1", review));
        assertEquals(f.boss, f.sql("select approver_id from approval_step where review_id = ? and seq = 1", review));
    }

    // Final review I-2: a reopen racing a cycle close must not leave a DRAFT review in a closed cycle
    @Test
    void reopenWhileCycleCloses_isRefused() throws Exception {
        f.exec("update review set state = 'FINAL' where cycle_id = ?::uuid", cycle);
        int v = rowVersion();
        UUID cycleId = UUID.fromString(cycle);
        Response r = whileLocked("select id from review_cycle where id = ? for update", cycleId,
                "update review_cycle set status = 'CLOSED', closed_at = now() where id = ?", cycleId,
                () -> f.as(f.hr).body(Map.of("rowVersion", v, "reason", "late fix"))
                        .post("/api/reviews/" + review + "/reopen"));
        assertEquals(409, r.statusCode(), r.asString());
        assertEquals("CYCLE_NOT_OPEN", r.jsonPath().getString("code"));
        assertEquals("FINAL", f.scalar("select state from review where id = ?", review));
    }
}
