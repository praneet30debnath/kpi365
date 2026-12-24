package com.kpi365.kpi;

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
class KpiRowLevelSecurityTest {

    @Inject @DataSource("migration") AgroalDataSource admin;
    @Inject AgroalDataSource app;

    UUID companyA, companyB, templateA, templateB;

    @BeforeEach
    void seed() throws SQLException {
        try (Connection c = admin.getConnection()) {
            c.createStatement().execute("truncate company cascade");
            companyA = id(c, "insert into company(name) values ('Acme') returning id");
            companyB = id(c, "insert into company(name) values ('Beta') returning id");
            templateA = template(c, companyA, UUID.randomUUID(), "sales|", "DRAFT");
            templateB = template(c, companyB, UUID.randomUUID(), "sales|", "DRAFT");
            field(c, companyA, templateA);
            field(c, companyB, templateB);
        }
    }

    @Test
    void tenantA_seesOnlyOwnTemplates() throws SQLException {
        assertEquals(List.of(templateA), ids("select id from kpi_template", companyA));
    }

    @Test
    void tenantA_seesOnlyOwnFields() throws SQLException {
        assertEquals(List.of(templateA), ids("select template_id from kpi_field", companyA));
    }

    @Test
    void insertFieldForOtherTenant_rejected() {
        SQLException e = assertThrows(SQLException.class, () -> {
            try (Connection c = app.getConnection()) {
                c.setAutoCommit(false);
                try {
                    scope(c, companyA);
                    field(c, companyB, templateB);
                } finally {
                    c.rollback();
                }
            }
        });
        assertTrue(e.getMessage().contains("row-level security"), e.getMessage());
    }

    @Test
    void twoPublishedWithSameKey_rejected() throws SQLException {
        try (Connection c = admin.getConnection()) {
            template(c, companyA, UUID.randomUUID(), "sales|", "PUBLISHED");
            SQLException e = assertThrows(SQLException.class,
                    () -> template(c, companyA, UUID.randomUUID(), "sales|", "PUBLISHED"));
            assertTrue(e.getMessage().contains("kpi_template_published_key_uq"), e.getMessage());
        }
    }

    @Test
    void twoDraftsInOneFamily_rejected() throws SQLException {
        try (Connection c = admin.getConnection()) {
            UUID family = UUID.randomUUID();
            template(c, companyA, family, "ops|", "DRAFT");
            assertThrows(SQLException.class, () -> template(c, companyA, family, "ops|", "DRAFT", 2));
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

    private static UUID id(Connection c, String sql) throws SQLException {
        ResultSet rs = c.createStatement().executeQuery(sql);
        rs.next();
        return rs.getObject(1, UUID.class);
    }

    private static UUID template(Connection c, UUID company, UUID family, String key, String status) throws SQLException {
        return template(c, company, family, key, status, 1);
    }

    private static UUID template(Connection c, UUID company, UUID family, String key, String status, int version)
            throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("""
                insert into kpi_template(company_id, family_id, version_no, name, match_key, status)
                values (?, ?, ?, 'T', ?, ?) returning id""")) {
            ps.setObject(1, company);
            ps.setObject(2, family);
            ps.setInt(3, version);
            ps.setString(4, key);
            ps.setString(5, status);
            ResultSet rs = ps.executeQuery();
            rs.next();
            return rs.getObject(1, UUID.class);
        }
    }

    private static void field(Connection c, UUID company, UUID template) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("""
                insert into kpi_field(company_id, template_id, position, name, type, weight)
                values (?, ?, (select count(*) from kpi_field where template_id = ?), 'F', 'RATING_1_5', 10)""")) {
            ps.setObject(1, company);
            ps.setObject(2, template);
            ps.setObject(3, template);
            ps.executeUpdate();
        }
    }
}
