package com.kpi365.review;

import com.kpi365.support.ReviewFixture;
import com.kpi365.support.TestData;
import com.kpi365.support.Tokens;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.response.ValidatableResponse;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;

@QuarkusTest
class ReviewVisibilityTest {

    @Inject ReviewFixture f;
    @Inject TestData data;

    String cycle;
    UUID review; // emp1's, rated by mgr

    @BeforeEach
    void seed() {
        f.build();
        cycle = f.openCycle();
        review = f.reviewOf(cycle, f.emp1);
        // marks and a score, as if mgr had rated already
        f.exec("update review_item set rating = 4, score = 4, comment = 'solid' where review_id = ? and field_id = ?",
                review, f.ratingField);
        f.exec("update review_item set target = 100, actual = 90, score = 4 where review_id = ? and field_id = ?",
                review, f.numericField);
        f.exec("update review set final_score = 4.00 where id = ?", review);
    }

    void setState(String state) {
        f.exec("update review set state = ? where id = ?", state, review);
    }

    ValidatableResponse read(UUID viewer) {
        return f.as(viewer).get("/api/reviews/" + review).then();
    }

    @Test
    void employee_beforeRated_seesNoMarks() {
        for (String state : new String[]{"DRAFT", "IN_APPROVAL"}) {
            setState(state);
            read(f.emp1).statusCode(200)
                    .body("state", is(state))
                    .body("finalScore", nullValue())
                    .body("items", hasSize(2))
                    .body("items.find { it.name == 'Revenue' }.target", is(100))
                    .body("items.find { it.name == 'Revenue' }.actual", nullValue())
                    .body("items.find { it.name == 'Revenue' }.score", nullValue())
                    .body("items.find { it.name == 'Teamwork' }.rating", nullValue())
                    .body("items.find { it.name == 'Teamwork' }.comment", nullValue())
                    .body("approvals", nullValue())
                    .body("viewerRoles", contains("EMPLOYEE"));
        }
    }

    @Test
    void employee_afterRated_seesMarks() {
        setState("RATED");
        read(f.emp1).statusCode(200)
                .body("finalScore", is(4.0f))
                .body("items.find { it.name == 'Teamwork' }.rating", is(4))
                .body("items.find { it.name == 'Teamwork' }.comment", is("solid"))
                .body("items.find { it.name == 'Revenue' }.score", is(4));
    }

    @Test
    void rater_seesMarksInDraft() {
        read(f.mgr).statusCode(200)
                .body("finalScore", is(4.0f))
                .body("items.find { it.name == 'Revenue' }.actual", is(90))
                .body("viewerRoles", containsInAnyOrder("RATER", "ANCESTOR"))
                .body("rater.id", is(f.mgr.toString()))
                .body("employee.id", is(f.emp1.toString()))
                .body("cycleName", is("Q1"));
    }

    @Test
    void ancestor_seesStatusButNoMarksBeforeRated() {
        read(f.boss).statusCode(200)
                .body("state", is("DRAFT"))
                .body("finalScore", nullValue())
                .body("items.find { it.name == 'Teamwork' }.rating", nullValue())
                .body("viewerRoles", contains("ANCESTOR"));
        setState("FINAL");
        read(f.ceo).statusCode(200).body("finalScore", is(4.0f));
    }

    @Test
    void approver_seesMarks() {
        setState("IN_APPROVAL");
        f.exec("insert into approval_step(company_id, review_id, round, seq, approver_id) values (?, ?, 1, 1, ?)",
                f.company, review, f.boss);
        read(f.boss).statusCode(200)
                .body("finalScore", is(4.0f))
                .body("viewerRoles", hasItems("APPROVER", "ANCESTOR"))
                .body("approvals", hasSize(1))
                .body("approvals[0].approver.id", is(f.boss.toString()))
                .body("approvals[0].decision", is("PENDING"));
    }

    @Test
    void unrelatedEmployee_404() {
        read(f.emp2).statusCode(404).body("code", is("REVIEW_NOT_FOUND"));
    }

    @Test
    void adminList_excludesOwnReview() {
        f.as(f.hr).get("/api/cycles/" + cycle + "/reviews").then().statusCode(200)
                .body("employee.id", not(hasItem(f.hr.toString())))
                .body("employee.id", hasItem(f.emp1.toString()))
                .body("", hasSize(5));
        f.as(f.hr).get("/api/cycles/" + cycle + "/reviews?needsRater=true").then()
                .body("employee.id", contains(f.ceo.toString()));
        f.as(f.emp1).get("/api/cycles/" + cycle + "/reviews").then().statusCode(403);
    }

    @Test
    void admin_seesMarks_butOwnReviewGetsEmployeeView() {
        read(f.hr).statusCode(200).body("finalScore", is(4.0f)).body("viewerRoles", contains("ADMIN"));
        UUID own = f.reviewOf(cycle, f.hr);
        f.exec("update review set final_score = 3.00 where id = ?", own);
        f.as(f.hr).get("/api/reviews/" + own).then().statusCode(200)
                .body("finalScore", nullValue())
                .body("viewerRoles", contains("EMPLOYEE"));
    }

    @Test
    void mine_listsOwnReviewsRedacted() {
        f.as(f.emp1).get("/api/reviews/mine").then().statusCode(200)
                .body("", hasSize(1))
                .body("[0].id", is(review.toString()))
                .body("[0].finalScore", nullValue());
        setState("RATED");
        f.as(f.emp1).get("/api/reviews/mine").then().body("[0].finalScore", is(4.0f));
    }

    @Test
    void team_listsWholeSubtree() {
        f.as(f.boss).get("/api/team").then().statusCode(200)
                .body("employee.id", containsInAnyOrder(f.mgr.toString(), f.emp1.toString(), f.emp2.toString()))
                .body("find { it.employee.id == '" + f.emp1 + "' }.finalScore", nullValue());
        f.as(f.mgr).get("/api/team?cycleId=" + cycle).then().statusCode(200)
                .body("employee.id", containsInAnyOrder(f.emp1.toString(), f.emp2.toString()))
                .body("find { it.employee.id == '" + f.emp1 + "' }.finalScore", is(4.0f)); // mgr rates emp1
        f.as(f.emp2).get("/api/team").then().statusCode(200).body("", hasSize(0));
    }

    @Test
    void otherCompany_404() {
        UUID beta = data.company("Beta");
        UUID outsider = data.user(beta, "x@beta.com", "password-123", true, null);
        given().header("Authorization", Tokens.bearer(outsider, beta, "x@beta.com", true))
                .get("/api/reviews/" + review).then().statusCode(404);
    }
}
