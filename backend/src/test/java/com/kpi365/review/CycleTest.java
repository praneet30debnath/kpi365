package com.kpi365.review;

import com.kpi365.support.ReviewFixture;
import com.kpi365.users.UserStatus;
import com.kpi365.support.TestData;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
class CycleTest {

    @Inject ReviewFixture f;
    @Inject TestData data;

    @BeforeEach
    void seed() {
        f.build();
    }

    int rowVersion(String cycleId) {
        return f.as(f.hr).get("/api/cycles/" + cycleId).then().extract().path("rowVersion");
    }

    @Test
    void create_draftCycle_201() {
        f.as(f.hr).body(f.cycleBody("Q1 2027")).post("/api/cycles").then().statusCode(201)
                .body("status", is("DRAFT")).body("name", is("Q1 2027"))
                .body("targetLockDate", is(ReviewFixture.today().plusDays(5).toString()))
                .body("approvalLevels", nullValue());
        f.as(f.hr).get("/api/cycles").then().statusCode(200).body("name", contains("Q1 2027"));
    }

    @Test
    void create_badDates_400() {
        Map<String, Object> body = f.cycleBody("Q1");
        body.put("targetLockDate", ReviewFixture.today().plusDays(200).toString());
        f.as(f.hr).body(body).post("/api/cycles").then().statusCode(400).body("code", is("INVALID_DATES"));
        Map<String, Object> reversed = f.cycleBody("Q1");
        reversed.put("endDate", ReviewFixture.today().minusDays(20).toString());
        f.as(f.hr).body(reversed).post("/api/cycles").then().statusCode(400).body("code", is("INVALID_DATES"));
        f.as(f.hr).body(Map.of("name", "")).post("/api/cycles").then().statusCode(400);
    }

    // Raters score a quarter after it ends: the ratings deadline may be up to 60 days past the period's end
    @Test
    void create_ratingsDueAfterPeriodEnds_201() {
        Map<String, Object> body = f.cycleBody("Q1 2027");
        body.put("endDate", ReviewFixture.today().plusDays(80).toString());
        body.put("ratingDeadline", ReviewFixture.today().plusDays(80 + 15).toString());
        f.as(f.hr).body(body).post("/api/cycles").then().statusCode(201)
                .body("ratingDeadline", is(ReviewFixture.today().plusDays(95).toString()));
        body.put("ratingDeadline", ReviewFixture.today().plusDays(80 + 60).toString());
        f.as(f.hr).body(body).post("/api/cycles").then().statusCode(201);
    }

    @Test
    void create_ratingsDueTooLate_orBeforeStart_400() {
        Map<String, Object> late = f.cycleBody("Q1");
        late.put("ratingDeadline", ReviewFixture.today().plusDays(80 + 61).toString());
        f.as(f.hr).body(late).post("/api/cycles").then().statusCode(400).body("code", is("INVALID_DATES"))
                .body("details", hasItem(containsString("60 days")));
        Map<String, Object> early = f.cycleBody("Q1");
        early.put("ratingDeadline", ReviewFixture.today().minusDays(30).toString());
        f.as(f.hr).body(early).post("/api/cycles").then().statusCode(400).body("code", is("INVALID_DATES"));
    }

    @Test
    void patch_draft_200_open_409() {
        String id = f.createCycle("Q1");
        f.as(f.hr).body(Map.of("rowVersion", rowVersion(id), "name", "Q1 2027")).patch("/api/cycles/" + id)
                .then().statusCode(200).body("name", is("Q1 2027"));
        f.as(f.hr).body(Map.of("rowVersion", rowVersion(id))).post("/api/cycles/" + id + "/open").then().statusCode(200);
        f.as(f.hr).body(Map.of("rowVersion", rowVersion(id), "name", "X")).patch("/api/cycles/" + id)
                .then().statusCode(409).body("code", is("CYCLE_NOT_DRAFT"));
    }

    @Test
    void open_createsReviewPerEmployee() {
        UUID invited = data.user(f.company, "new@acme.com", null, false, f.mgr);
        f.exec("update app_user set role_title = 'Sales' where id = ?", invited);
        UUID gone = f.user("gone@acme.com", false, f.mgr, "Sales");
        data.setUserStatus(gone, UserStatus.DEACTIVATED);

        String id = f.openCycle();
        f.as(f.hr).get("/api/cycles/" + id).then().body("status", is("OPEN"));
        // hr, ceo, boss, mgr, emp1, emp2 and the invited user; not the deactivated one
        assertEquals(7, f.count("select count(*) from review where cycle_id = ?::uuid", id));
        assertNull(f.reviewOf(id, gone));
        UUID r = f.reviewOf(id, f.emp1);
        assertEquals(f.mgr, f.sql("select rater_id from review where id = ?", r));
        assertEquals(f.template, f.sql("select template_id from review where id = ?", r));
        assertEquals(2, f.count("select count(*) from review_item where review_id = ?", r));
        assertEquals("DRAFT", f.scalar("select state from review where id = ?", r));
    }

    @Test
    void open_noManager_raterNull() {
        String id = f.openCycle();
        assertNull(f.sql("select rater_id from review where id = ?", f.reviewOf(id, f.hr)));
        f.as(f.hr).get("/api/cycles/" + id + "/overview").then().statusCode(200)
                .body("needsRater", is(2)) // hr and ceo
                .body("counts.DRAFT", is(6));
    }

    @Test
    void open_deactivatedManager_raterNull() {
        data.setUserStatus(f.mgr, UserStatus.DEACTIVATED);
        String id = f.openCycle();
        assertNull(f.sql("select rater_id from review where id = ?", f.reviewOf(id, f.emp1)));
    }

    @Test
    void open_noTemplate_templateNull() {
        UUID ops = f.user("ops@acme.com", false, f.boss, "Ops");
        String id = f.openCycle();
        UUID r = f.reviewOf(id, ops);
        assertNull(f.sql("select template_id from review where id = ?", r));
        assertEquals(0, f.count("select count(*) from review_item where review_id = ?", r));
        f.as(f.hr).get("/api/cycles/" + id + "/overview").then()
                .body("needsTemplate", is(2)); // hr (no role) and ops
    }

    @Test
    void open_snapshotsSettings() {
        String id = f.openCycle();
        f.as(f.hr).body(Map.of("approvalLevels", 0, "challengeWindowDays", 3)).patch("/api/company/settings")
                .then().statusCode(200);
        f.as(f.hr).get("/api/cycles/" + id).then().body("approvalLevels", is(2)).body("challengeWindowDays", is(7));
    }

    @Test
    void openSecondCycle_409() {
        f.openCycle();
        String second = f.createCycle("Q2");
        f.as(f.hr).body(Map.of("rowVersion", rowVersion(second))).post("/api/cycles/" + second + "/open")
                .then().statusCode(409).body("code", is("CYCLE_ALREADY_OPEN"));
        assertEquals(0, f.count("select count(*) from review where cycle_id = ?::uuid", second));
    }

    @Test
    void open_staleRowVersion_409() {
        String id = f.createCycle("Q1");
        f.as(f.hr).body(Map.of("rowVersion", 99)).post("/api/cycles/" + id + "/open")
                .then().statusCode(409).body("code", is("STALE_VERSION"));
    }

    @Test
    void close_withNonFinalReviews_409() {
        String id = f.openCycle();
        f.as(f.hr).body(Map.of("rowVersion", rowVersion(id))).post("/api/cycles/" + id + "/close")
                .then().statusCode(409).body("code", is("REVIEWS_NOT_FINAL"))
                .body("details", hasSize(6))
                .body("details.reviewId", hasItem(f.reviewOf(id, f.emp1).toString()));
    }

    @Test
    void close_allFinalOrCancelled_200() {
        String id = f.openCycle();
        f.exec("update review set state = 'FINAL' where cycle_id = ?::uuid", id);
        f.exec("update review set state = 'CANCELLED' where id = ?", f.reviewOf(id, f.emp2));
        f.as(f.hr).body(Map.of("rowVersion", rowVersion(id))).post("/api/cycles/" + id + "/close")
                .then().statusCode(200).body("status", is("CLOSED"));
        // a closed cycle no longer blocks opening the next one
        String next = f.createCycle("Q2");
        f.as(f.hr).body(Map.of("rowVersion", rowVersion(next))).post("/api/cycles/" + next + "/open")
                .then().statusCode(200);
    }

    @Test
    void delete_draftOnly() {
        String draft = f.createCycle("Q0");
        f.as(f.hr).delete("/api/cycles/" + draft).then().statusCode(204);
        f.as(f.hr).get("/api/cycles/" + draft).then().statusCode(404);
        String open = f.openCycle();
        f.as(f.hr).delete("/api/cycles/" + open).then().statusCode(409).body("code", is("CYCLE_NOT_DRAFT"));
    }

    @Test
    void nonAdmin_403() {
        f.as(f.emp1).get("/api/cycles").then().statusCode(403);
        f.as(f.emp1).body(f.cycleBody("Q1")).post("/api/cycles").then().statusCode(403);
    }
}
