package com.kpi365.review;

import io.agroal.api.AgroalDataSource;
import io.quarkus.agroal.DataSource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
class ReviewRowLevelSecurityTest {

    @Inject @DataSource("migration") AgroalDataSource admin;
    @Inject AgroalDataSource app;

    record Tenant(UUID company, UUID user, UUID template, UUID field, UUID cycle, UUID review) {}

    Tenant a, b;

    @BeforeEach
    void seed() throws SQLException {
        try (Connection c = admin.getConnection()) {
            c.createStatement().execute("truncate company cascade");
            a = tenant(c, "Acme");
            b = tenant(c, "Beta");
        }
    }

    @Test
    void tenantA_seesOnlyOwnCyclesAndReviews() throws SQLException {
        assertEquals(List.of(a.cycle), ids("select id from review_cycle", a.company));
        assertEquals(List.of(a.review), ids("select id from review", a.company));
    }

    @Test
    void tenantA_seesOnlyOwnItemsStepsAndDisputes() throws SQLException {
        assertEquals(List.of(a.review), ids("select review_id from review_item", a.company));
        assertEquals(List.of(a.review), ids("select review_id from approval_step", a.company));
        assertEquals(List.of(a.review), ids("select review_id from dispute", a.company));
    }

    @Test
    void insertReviewForOtherTenant_rejected() {
        SQLException e = assertThrows(SQLException.class, () -> {
            try (Connection c = app.getConnection()) {
                c.setAutoCommit(false);
                try {
                    scope(c, a.company);
                    review(c, b.company, b.cycle, b.user, b.template);
                } finally {
                    c.rollback();
                }
            }
        });
        assertTrue(e.getMessage().contains("row-level security"), e.getMessage());
    }

    @Test
    void reviewPointingAtOtherCompanysTemplate_rejected() throws SQLException {
        try (Connection c = admin.getConnection()) {
            UUID other = user(c, a.company, "other@acme.com");
            SQLException e = assertThrows(SQLException.class, () -> review(c, a.company, a.cycle, other, b.template));
            assertTrue(e.getMessage().contains("foreign key"), e.getMessage());
        }
    }

    @Test
    void twoOpenCyclesInOneCompany_rejected() throws SQLException {
        try (Connection c = admin.getConnection()) {
            SQLException e = assertThrows(SQLException.class, () -> cycle(c, a.company, "OPEN"));
            assertTrue(e.getMessage().contains("review_cycle_one_open_uq"), e.getMessage());
        }
    }

    @Test
    void twoReviewsForSameEmployeeInCycle_rejected() throws SQLException {
        try (Connection c = admin.getConnection()) {
            SQLException e = assertThrows(SQLException.class, () -> review(c, a.company, a.cycle, a.user, a.template));
            assertTrue(e.getMessage().contains("review_cycle_employee_uq"), e.getMessage());
        }
    }

    // --- helpers ---

    private Tenant tenant(Connection c, String name) throws SQLException {
        UUID company = one(c, "insert into company(name) values (?) returning id", name);
        UUID user = user(c, company, "emp@" + name.toLowerCase() + ".com");
        UUID template = one(c, """
                insert into kpi_template(company_id, family_id, name, match_key, status)
                values (?, gen_random_uuid(), 'T', 'sales|', 'PUBLISHED') returning id""", company);
        UUID field = one(c, """
                insert into kpi_field(company_id, template_id, position, name, type, weight)
                values (?, ?, 0, 'F', 'RATING_1_5', 100) returning id""", company, template);
        UUID cycle = cycle(c, company, "OPEN");
        UUID review = review(c, company, cycle, user, template);
        one(c, "insert into review_item(company_id, review_id, field_id) values (?, ?, ?) returning id",
                company, review, field);
        one(c, "insert into approval_step(company_id, review_id, round, seq, approver_id) values (?, ?, 1, 1, ?) returning id",
                company, review, user);
        one(c, "insert into dispute(company_id, review_id, round, reason) values (?, ?, 1, 'why') returning id",
                company, review);
        return new Tenant(company, user, template, field, cycle, review);
    }

    private static UUID user(Connection c, UUID company, String email) throws SQLException {
        return one(c, "insert into app_user(company_id, email, name, status) values (?, ?, ?, 'ACTIVE') returning id",
                company, email, email);
    }

    private static UUID cycle(Connection c, UUID company, String status) throws SQLException {
        return one(c, """
                insert into review_cycle(company_id, name, start_date, end_date, target_lock_date, rating_deadline, status)
                values (?, 'Q1', date '2027-01-01', date '2027-03-31', date '2027-01-15', date '2027-03-31', ?) returning id""",
                company, status);
    }

    private static UUID review(Connection c, UUID company, UUID cycle, UUID employee, UUID template) throws SQLException {
        return one(c, "insert into review(company_id, cycle_id, employee_id, template_id) values (?, ?, ?, ?) returning id",
                company, cycle, employee, template);
    }

    private static UUID one(Connection c, String sql, Object... args) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
            ResultSet rs = ps.executeQuery();
            rs.next();
            return rs.getObject(1, UUID.class);
        }
    }

    private List<UUID> ids(String sql, UUID tenant) throws SQLException {
        try (Connection c = app.getConnection()) {
            c.setAutoCommit(false);
            try {
                scope(c, tenant);
                ResultSet rs = c.createStatement().executeQuery(sql);
                List<UUID> out = new ArrayList<>();
                while (rs.next()) out.add(rs.getObject(1, UUID.class));
                return out;
            } finally {
                c.rollback();
            }
        }
    }

    private static void scope(Connection c, UUID tenant) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("select set_config('app.company_id', ?, true)")) {
            ps.setString(1, tenant.toString());
            ps.execute();
        }
    }
}
