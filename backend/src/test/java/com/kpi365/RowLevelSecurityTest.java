package com.kpi365;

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

/** Proves tenant isolation is enforced by Postgres itself, independent of application code. */
@QuarkusTest
class RowLevelSecurityTest {

    @Inject
    @DataSource("migration")
    AgroalDataSource admin;

    @Inject
    AgroalDataSource app;

    UUID companyA, companyB, userA, userB;

    @BeforeEach
    void seed() throws SQLException {
        try (Connection c = admin.getConnection()) {
            c.createStatement().execute("truncate company cascade");
            companyA = insertCompany(c, "Acme");
            companyB = insertCompany(c, "Beta");
            userA = insertUserRaw(c, companyA, "a@acme.com");
            userB = insertUserRaw(c, companyB, "b@beta.com");
        }
    }

    @Test
    void appRole_isNotSuperuser() throws SQLException {
        try (Connection c = app.getConnection();
             ResultSet rs = c.createStatement().executeQuery("select rolsuper from pg_roles where rolname = current_user")) {
            assertTrue(rs.next());
            assertFalse(rs.getBoolean(1));
        }
    }

    @Test
    void noTenantSet_seesNothing() throws SQLException {
        assertEquals(0, userIds(null, false).size());
    }

    @Test
    void tenantA_seesOnlyA() throws SQLException {
        assertEquals(List.of(userA), userIds(companyA, false));
    }

    @Test
    void bypass_seesAll() throws SQLException {
        assertEquals(2, userIds(null, true).size());
    }

    @Test
    void insertIntoOtherTenant_rejected() {
        SQLException e = assertThrows(SQLException.class, () -> {
            try (Connection c = app.getConnection()) {
                c.setAutoCommit(false);
                try {
                    scope(c, companyA, false);
                    insertUserRaw(c, companyB, "intruder@beta.com");
                } finally {
                    c.rollback();
                }
            }
        });
        assertTrue(e.getMessage().contains("row-level security"), e.getMessage());
    }

    @Test
    void companyTable_tenantSeesOnlyOwnRow() throws SQLException {
        try (Connection c = app.getConnection()) {
            c.setAutoCommit(false);
            try {
                scope(c, companyA, false);
                ResultSet rs = c.createStatement().executeQuery("select id from company");
                List<UUID> ids = new ArrayList<>();
                while (rs.next()) ids.add(rs.getObject(1, UUID.class));
                assertEquals(List.of(companyA), ids);
            } finally {
                c.rollback();
            }
        }
    }

    private List<UUID> userIds(UUID tenant, boolean bypass) throws SQLException {
        try (Connection c = app.getConnection()) {
            c.setAutoCommit(false);
            try {
                scope(c, tenant, bypass);
                ResultSet rs = c.createStatement().executeQuery("select id from app_user order by email");
                List<UUID> ids = new ArrayList<>();
                while (rs.next()) ids.add(rs.getObject(1, UUID.class));
                return ids;
            } finally {
                c.rollback();
            }
        }
    }

    private static void scope(Connection c, UUID tenant, boolean bypass) throws SQLException {
        if (tenant != null) {
            try (PreparedStatement ps = c.prepareStatement("select set_config('app.company_id', ?, true)")) {
                ps.setString(1, tenant.toString());
                ps.execute();
            }
        }
        if (bypass) {
            c.createStatement().execute("select set_config('app.bypass_rls', 'on', true)");
        }
    }

    private static UUID insertCompany(Connection c, String name) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("insert into company(name) values (?) returning id")) {
            ps.setString(1, name);
            ResultSet rs = ps.executeQuery();
            rs.next();
            return rs.getObject(1, UUID.class);
        }
    }

    private static UUID insertUserRaw(Connection c, UUID company, String email) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "insert into app_user(company_id, email, name) values (?, ?, ?) returning id")) {
            ps.setObject(1, company);
            ps.setString(2, email);
            ps.setString(3, email);
            ResultSet rs = ps.executeQuery();
            rs.next();
            return rs.getObject(1, UUID.class);
        }
    }
}
