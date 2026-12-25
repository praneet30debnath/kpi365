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

@QuarkusTest
class MarkTest {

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

    Response marks(UUID who, List<Map<String, Object>> items) {
        return f.as(who).body(Map.of("rowVersion", rowVersion(), "items", items)).put("/api/reviews/" + review + "/marks");
    }

    static Map<String, Object> item(UUID field, String key, Object value) {
        Map<String, Object> m = new HashMap<>();
        m.put("fieldId", field.toString());
        m.put(key, value);
        return m;
    }

    @Test
    void saveMarks_scoresCompleteItemsOnly() {
        marks(f.mgr, List.of(item(f.ratingField, "rating", 4))).then().statusCode(200)
                .body("items.find { it.name == 'Teamwork' }.score", is(4))
                .body("items.find { it.name == 'Revenue' }.score", nullValue())
                .body("finalScore", nullValue());
        f.exec("update review_item set target = 1000000 where review_id = ? and field_id = ?", review, f.numericField);
        Map<String, Object> revenue = item(f.numericField, "actual", 850000);
        revenue.put("comment", "Good quarter");
        marks(f.mgr, List.of(revenue)).then().statusCode(200)
                .body("items.find { it.name == 'Revenue' }.score", is(3))
                .body("items.find { it.name == 'Revenue' }.comment", is("Good quarter"))
                .body("items.find { it.name == 'Teamwork' }.rating", is(4)) // untouched by the second save
                .body("finalScore", is(3.6f)); // 4×60 + 3×40
    }

    @Test
    void saveMarks_notRater_403() {
        marks(f.boss, List.of(item(f.ratingField, "rating", 4))).then().statusCode(403).body("code", is("NOT_YOUR_REVIEW"));
        marks(f.emp1, List.of(item(f.ratingField, "rating", 5))).then().statusCode(403);
        marks(f.hr, List.of(item(f.ratingField, "rating", 5))).then().statusCode(403); // admins don't rate others
    }

    @Test
    void saveMarks_clientScoreIgnored() {
        Map<String, Object> m = item(f.ratingField, "rating", 2);
        m.put("score", 5);
        marks(f.mgr, List.of(m)).then().statusCode(200).body("items.find { it.name == 'Teamwork' }.score", is(2));
    }

    @Test
    void saveMarks_badRating_400() {
        marks(f.mgr, List.of(item(f.ratingField, "rating", 6))).then().statusCode(400)
                .body("code", is("RATING_OUT_OF_RANGE")).body("details[0].fieldId", is(f.ratingField.toString()));
        marks(f.mgr, List.of(item(f.ratingField, "rating", 3.7))).then().statusCode(400).body("code", is("INVALID_NUMBER"));
    }

    @Test
    void saveMarks_numericWithoutTarget_400() {
        marks(f.mgr, List.of(item(f.numericField, "actual", 10))).then().statusCode(400)
                .body("code", is("INPUT_MISSING")).body("details[0].fieldId", is(f.numericField.toString()));
    }

    @Test
    void saveMarks_notDraft_409() {
        f.exec("update review set state = 'IN_APPROVAL' where id = ?", review);
        marks(f.mgr, List.of(item(f.ratingField, "rating", 4))).then().statusCode(409).body("code", is("INVALID_TRANSITION"));
    }

    Response importActuals(UUID who, String csv) {
        return f.as(who).contentType("text/csv").body(csv.getBytes()).post("/api/cycles/" + cycle + "/actuals/import");
    }

    @Test
    void actualsImport_setsMarks() {
        f.exec("update review_item set target = 100 where field_id = ?", f.numericField);
        importActuals(f.mgr, "employee_email,field,value\nemp1@acme.com,Revenue,95\nemp1@acme.com,Teamwork,5\n"
                + "emp2@acme.com,teamwork,3\n").then().statusCode(200).body("updated", is(3));
        f.as(f.mgr).get("/api/reviews/" + review).then()
                .body("items.find { it.name == 'Revenue' }.score", is(4))
                .body("finalScore", is(5 * 0.6f + 4 * 0.4f));
    }

    @Test
    void actualsImport_onlyOwnReports() {
        f.exec("update review_item set target = 100 where field_id = ?", f.numericField);
        importActuals(f.boss, "employee_email,field,value\nemp1@acme.com,Revenue,95\nmgr@acme.com,Teamwork,4\n")
                .then().statusCode(422).body("code", is("CSV_INVALID"))
                .body("details.row", contains(2));
        assertNull(f.scalar("select actual from review_item where review_id = ? and field_id = ?", review, f.numericField));
    }

    @Test
    void actualsImport_badValues_422() {
        importActuals(f.mgr, "employee_email,field,value\nemp1@acme.com,Teamwork,7\nemp1@acme.com,Revenue,10\n")
                .then().statusCode(422)
                .body("details.row", contains(2, 3)); // rating out of range; revenue has no target yet
    }
}
