package com.kpi365.review;

import com.kpi365.support.ReviewFixture;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
class ReportTest {

    @Inject ReviewFixture f;

    String cycle;
    UUID r1, r2;

    @BeforeEach
    void seed() {
        f.build();
        cycle = f.openCycle();
        r1 = f.reviewOf(cycle, f.emp1);
        r2 = f.reviewOf(cycle, f.emp2);
        f.exec("update review_item set score = 4 where review_id in (?, ?)", r1, r2);
        f.exec("update review set state = 'FINAL', final_score = 4.00 where id = ?", r1);
        f.exec("update review set final_score = 4.00 where id = ?", r2); // still DRAFT
    }

    List<List<String>> csv(String body) {
        return body.lines().map(l -> Arrays.asList(l.split(",", -1))).toList();
    }

    List<String> rowFor(List<List<String>> rows, String email) {
        return rows.stream().filter(r -> r.contains(email)).findFirst().orElseThrow();
    }

    @Test
    void report_listsAllButViewer() {
        f.as(f.hr).get("/api/cycles/" + cycle + "/report").then().statusCode(200)
                .body("", hasSize(5))
                .body("find { it.employee.email == 'emp1@acme.com' }.finalScore", is(4.0f))
                .body("find { it.employee.email == 'emp1@acme.com' }.state", is("FINAL"))
                .body("find { it.employee.email == 'emp1@acme.com' }.rater.name", is("mgr@acme.com"))
                .body("find { it.employee.email == 'emp1@acme.com' }.items.field", contains("Teamwork", "Revenue"))
                .body("find { it.employee.email == 'emp1@acme.com' }.items.score", contains(4, 4));
    }

    @Test
    void report_excludesViewer() {
        f.as(f.hr).get("/api/cycles/" + cycle + "/report").then()
                .body("employee.email", not(hasItem("hr@acme.com")));
        String body = f.as(f.hr).get("/api/cycles/" + cycle + "/report.csv").then().statusCode(200).extract().asString();
        assertFalse(body.contains("hr@acme.com"));
    }

    @Test
    void reportCsv_hasFieldColumns() {
        String body = f.as(f.hr).get("/api/cycles/" + cycle + "/report.csv").then().statusCode(200)
                .contentType(containsString("text/csv"))
                .header("Content-Disposition", containsString("attachment"))
                .extract().asString();
        List<List<String>> rows = csv(body);
        assertEquals(List.of("employee_name", "employee_email", "role_title", "department", "rater", "state",
                "final_score", "Teamwork", "Revenue"), rows.get(0));
        assertEquals(List.of("emp1@acme.com", "emp1@acme.com", "Sales", "", "mgr@acme.com", "FINAL", "4.00", "4", "4"),
                rowFor(rows, "emp1@acme.com"));
        assertEquals(6, rows.size()); // header + 5
    }

    @Test
    void managerExport_hidesUnratedScores() {
        String body = f.as(f.boss).get("/api/team/export.csv").then().statusCode(200).extract().asString();
        List<List<String>> rows = csv(body);
        assertEquals("4.00", rowFor(rows, "emp1@acme.com").get(6));              // FINAL: visible to the boss
        assertEquals(List.of("", "", ""), rowFor(rows, "emp2@acme.com").subList(6, 9)); // DRAFT: hidden
        assertEquals(4, rows.size()); // header + mgr, emp1, emp2
        String asRater = f.as(f.mgr).get("/api/team/export.csv").then().statusCode(200).extract().asString();
        assertEquals("4.00", rowFor(csv(asRater), "emp2@acme.com").get(6));      // mgr rates emp2
    }

    @Test
    void csv_escapesFormulaCells() {
        f.exec("update app_user set name = '=HYPERLINK(1)' where id = ?", f.emp2);
        String body = f.as(f.hr).get("/api/cycles/" + cycle + "/report.csv").then().statusCode(200).extract().asString();
        assertTrue(body.contains("'=HYPERLINK(1)"), body);
        assertFalse(body.contains(",=HYPERLINK"), body);
    }

    @Test
    void nonAdminReport_403() {
        f.as(f.mgr).get("/api/cycles/" + cycle + "/report").then().statusCode(403);
        f.as(f.mgr).get("/api/cycles/" + cycle + "/report.csv").then().statusCode(403);
    }
}
