package com.kpi365.support;

import io.agroal.api.AgroalDataSource;
import io.quarkus.agroal.DataSource;
import io.restassured.http.ContentType;
import io.restassured.specification.RequestSpecification;
import jakarta.inject.Singleton;
import jakarta.inject.Inject;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static io.restassured.RestAssured.given;

/**
 * A company ready for a review cycle: admin {@code hr} (no manager, no role), hierarchy
 * {@code ceo → boss → mgr → emp1, emp2} (all role "Sales", active), and a published "Sales" template with a rating
 * field (weight 60) and a numeric INR field (weight 40, higher is better, default bands).
 */
@Singleton // not a client proxy, so the public id fields read directly
public class ReviewFixture {

    @Inject TestData data;
    @Inject @DataSource("migration") AgroalDataSource admin;

    public UUID company, hr, ceo, boss, mgr, emp1, emp2, template, ratingField, numericField;
    final Map<UUID, String> emails = new HashMap<>();
    final Map<UUID, Boolean> admins = new HashMap<>();

    public ReviewFixture build() {
        data.deleteAll();
        emails.clear();
        admins.clear();
        company = data.company("Acme");
        hr = user("hr@acme.com", true, null, null);
        ceo = user("ceo@acme.com", false, null, "Sales");
        boss = user("boss@acme.com", false, ceo, "Sales");
        mgr = user("mgr@acme.com", false, boss, "Sales");
        emp1 = user("emp1@acme.com", false, mgr, "Sales");
        emp2 = user("emp2@acme.com", false, mgr, "Sales");
        template = sql("""
                insert into kpi_template(company_id, family_id, name, role_title, match_key, status, published_at)
                values (?, gen_random_uuid(), 'Sales KPIs', 'Sales', 'sales|', 'PUBLISHED', now()) returning id""", company);
        ratingField = sql("""
                insert into kpi_field(company_id, template_id, position, name, type, weight)
                values (?, ?, 0, 'Teamwork', 'RATING_1_5', 60) returning id""", company, template);
        numericField = sql("""
                insert into kpi_field(company_id, template_id, position, name, type, unit, weight, direction,
                                      band5, band4, band3, band2)
                values (?, ?, 1, 'Revenue', 'NUMERIC', 'INR', 40, 'HIGHER_BETTER', 100, 90, 75, 50) returning id""",
                company, template);
        return this;
    }

    public UUID user(String email, boolean isAdmin, UUID manager, String role) {
        UUID id = data.user(company, email, "password-123", isAdmin, manager);
        if (role != null) exec("update app_user set role_title = ? where id = ?", role, id);
        emails.put(id, email);
        admins.put(id, isAdmin);
        return id;
    }

    public void makeAdmin(UUID user) {
        exec("update app_user set is_admin = true where id = ?", user);
        admins.put(user, true);
    }

    public RequestSpecification as(UUID user) {
        return given().header("Authorization", Tokens.bearer(user, company, emails.get(user), admins.get(user)))
                .contentType(ContentType.JSON);
    }

    public static LocalDate today() {
        return LocalDate.now(ZoneOffset.UTC);
    }

    public Map<String, Object> cycleBody(String name) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("startDate", today().minusDays(10).toString());
        m.put("endDate", today().plusDays(80).toString());
        m.put("targetLockDate", today().plusDays(5).toString());
        m.put("ratingDeadline", today().plusDays(60).toString());
        return m;
    }

    public String createCycle(String name) {
        return as(hr).body(cycleBody(name)).post("/api/cycles").then().statusCode(201).extract().path("id");
    }

    public String openCycle() {
        String id = createCycle("Q1");
        int v = as(hr).get("/api/cycles/" + id).then().extract().path("rowVersion");
        as(hr).body(Map.of("rowVersion", v)).post("/api/cycles/" + id + "/open").then().statusCode(200);
        return id;
    }

    /** The review of {@code employee} in {@code cycleId}, read straight from the database. */
    public UUID reviewOf(String cycleId, UUID employee) {
        return sql("select id from review where cycle_id = ?::uuid and employee_id = ?", cycleId, employee);
    }

    public void exec(String sql, Object... args) {
        try (Connection c = admin.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
            ps.executeUpdate();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public UUID sql(String sql, Object... args) {
        Object v = scalar(sql, args);
        return v == null ? null : (UUID) v;
    }

    public Object scalar(String sql, Object... args) {
        try (Connection c = admin.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
            ResultSet rs = ps.executeQuery();
            return rs.next() ? rs.getObject(1) : null;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public long count(String sql, Object... args) {
        return ((Number) scalar(sql, args)).longValue();
    }
}
