package com.kpi365.review;

import com.kpi365.support.ReviewFixture;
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
class CycleFixupTest {

    @Inject ReviewFixture f;
    @Inject TestData data;

    String cycle;

    @BeforeEach
    void seed() {
        f.build();
        cycle = f.openCycle();
    }

    int rowVersion(UUID review) {
        return f.as(f.hr).get("/api/reviews/" + review).then().statusCode(200).extract().path("rowVersion");
    }

    @Test
    void assignRater_200() {
        UUID r = f.reviewOf(cycle, f.ceo);
        f.as(f.hr).body(Map.of("rowVersion", rowVersion(r), "raterId", f.boss.toString()))
                .put("/api/reviews/" + r + "/rater").then().statusCode(200)
                .body("rater.id", is(f.boss.toString()));
        assertEquals(1, f.count("select count(*) from audit_event where action = 'RATER_ASSIGNED' and entity_id = ?", r));
    }

    @Test
    void assignRater_employeeThemself_400() {
        UUID r = f.reviewOf(cycle, f.ceo);
        f.as(f.hr).body(Map.of("rowVersion", rowVersion(r), "raterId", f.ceo.toString()))
                .put("/api/reviews/" + r + "/rater").then().statusCode(400).body("code", is("INVALID_RATER"));
        f.as(f.hr).body(Map.of("rowVersion", rowVersion(r), "raterId", UUID.randomUUID().toString()))
                .put("/api/reviews/" + r + "/rater").then().statusCode(400).body("code", is("INVALID_RATER"));
    }

    @Test
    void assignTemplate_rebuildsItems() {
        UUID ops = f.user("ops@acme.com", false, f.boss, "Ops");
        UUID joinerReview = UUID.fromString(f.as(f.hr).body(Map.of("employeeId", ops.toString()))
                .post("/api/cycles/" + cycle + "/reviews").then().statusCode(201).extract().path("id"));
        assertEquals(0, f.count("select count(*) from review_item where review_id = ?", joinerReview));
        f.as(f.hr).body(Map.of("rowVersion", rowVersion(joinerReview), "templateId", f.template.toString()))
                .put("/api/reviews/" + joinerReview + "/template").then().statusCode(200)
                .body("templateId", is(f.template.toString()))
                .body("items", hasSize(2));
    }

    @Test
    void assignTemplate_notPublished_400() {
        UUID draft = f.sql("""
                insert into kpi_template(company_id, family_id, name, match_key, status)
                values (?, gen_random_uuid(), 'Draft', 'ops|', 'DRAFT') returning id""", f.company);
        UUID r = f.reviewOf(cycle, f.emp1);
        f.as(f.hr).body(Map.of("rowVersion", rowVersion(r), "templateId", draft.toString()))
                .put("/api/reviews/" + r + "/template").then().statusCode(400).body("code", is("TEMPLATE_NOT_PUBLISHED"));
    }

    @Test
    void assignTemplate_afterMarks_409() {
        UUID r = f.reviewOf(cycle, f.emp1);
        f.exec("update review_item set rating = 3 where review_id = ? and field_id = ?", r, f.ratingField);
        f.as(f.hr).body(Map.of("rowVersion", rowVersion(r), "templateId", f.template.toString()))
                .put("/api/reviews/" + r + "/template").then().statusCode(409).body("code", is("MARKS_ENTERED"));
    }

    @Test
    void addJoiner_201_thenDuplicate_409() {
        UUID joiner = f.user("joiner@acme.com", false, f.mgr, "Sales");
        f.as(f.hr).body(Map.of("employeeId", joiner.toString())).post("/api/cycles/" + cycle + "/reviews")
                .then().statusCode(201)
                .body("rater.id", is(f.mgr.toString()))
                .body("items", hasSize(2))
                .body("state", is("DRAFT"));
        f.as(f.hr).body(Map.of("employeeId", joiner.toString())).post("/api/cycles/" + cycle + "/reviews")
                .then().statusCode(409).body("code", is("REVIEW_EXISTS"));
    }

    @Test
    void exclude_cancelsReview() {
        UUID r = f.reviewOf(cycle, f.emp2);
        f.as(f.hr).body(Map.of("rowVersion", rowVersion(r))).post("/api/reviews/" + r + "/exclude")
                .then().statusCode(400);
        f.as(f.hr).body(Map.of("rowVersion", rowVersion(r), "reason", "On long leave"))
                .post("/api/reviews/" + r + "/exclude").then().statusCode(200).body("state", is("CANCELLED"));
        assertEquals(1, f.count("select count(*) from audit_event where action = 'REVIEW_EXCLUDED' and entity_id = ?", r));
    }

    @Test
    void fixup_onClosedCycle_409() {
        f.exec("update review set state = 'FINAL' where cycle_id = ?::uuid", cycle);
        int v = f.as(f.hr).get("/api/cycles/" + cycle).then().extract().path("rowVersion");
        f.as(f.hr).body(Map.of("rowVersion", v)).post("/api/cycles/" + cycle + "/close").then().statusCode(200);
        UUID joiner = f.user("late@acme.com", false, f.mgr, "Sales");
        f.as(f.hr).body(Map.of("employeeId", joiner.toString())).post("/api/cycles/" + cycle + "/reviews")
                .then().statusCode(409).body("code", is("CYCLE_NOT_OPEN"));
        UUID r = f.reviewOf(cycle, f.ceo);
        f.as(f.hr).body(Map.of("rowVersion", rowVersion(r), "raterId", f.boss.toString()))
                .put("/api/reviews/" + r + "/rater").then().statusCode(409).body("code", is("CYCLE_NOT_OPEN"));
    }

    @Test
    void fixup_nonDraftReview_409() {
        UUID r = f.reviewOf(cycle, f.emp1);
        f.exec("update review set state = 'IN_APPROVAL' where id = ?", r);
        f.as(f.hr).body(Map.of("rowVersion", rowVersion(r), "raterId", f.boss.toString()))
                .put("/api/reviews/" + r + "/rater").then().statusCode(409).body("code", is("INVALID_TRANSITION"));
    }

    @Test
    void fixup_ownReview_403() {
        UUID own = f.reviewOf(cycle, f.hr);
        f.as(f.hr).body(Map.of("rowVersion", 0, "raterId", f.ceo.toString()))
                .put("/api/reviews/" + own + "/rater").then().statusCode(403).body("code", is("OWN_REVIEW"));
    }

    @Test
    void staleRowVersion_409() {
        UUID r = f.reviewOf(cycle, f.ceo);
        f.as(f.hr).body(Map.of("rowVersion", 42, "raterId", f.boss.toString()))
                .put("/api/reviews/" + r + "/rater").then().statusCode(409).body("code", is("STALE_VERSION"));
    }

    @Test
    void nonAdmin_403() {
        UUID r = f.reviewOf(cycle, f.emp1);
        f.as(f.mgr).body(Map.of("rowVersion", 0, "raterId", f.boss.toString()))
                .put("/api/reviews/" + r + "/rater").then().statusCode(403);
    }
}
