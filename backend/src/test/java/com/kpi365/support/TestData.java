package com.kpi365.support;

import com.kpi365.auth.PasswordHasher;
import com.kpi365.company.Company;
import com.kpi365.company.CompanyStatus;
import com.kpi365.tenancy.SystemScoped;
import com.kpi365.users.AppUser;
import com.kpi365.users.UserStatus;
import io.agroal.api.AgroalDataSource;
import io.quarkus.agroal.DataSource;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.UUID;

/** Seeds and clears data for tests, bypassing tenant isolation. */
@ApplicationScoped
public class TestData {

    @Inject @DataSource("migration") AgroalDataSource admin;
    @Inject PasswordHasher hasher;
    @Inject EntityManager em;

    public void deleteAll() {
        try (Connection c = admin.getConnection()) {
            c.createStatement().execute("""
                    truncate company, app_user, refresh_token, one_time_token, email_outbox, audit_event, kpi_template, kpi_field, review_cycle, review, review_item, approval_step, dispute cascade
                    """);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Transactional @SystemScoped
    public UUID company(String name) {
        Company c = new Company();
        c.name = name;
        c.status = CompanyStatus.ACTIVE;
        c.persist();
        return c.id;
    }

    /** Inserts with a fixed id (for @JwtSecurity claims, which must be constants). */
    public UUID companyWithId(UUID id, String name) {
        try (Connection c = admin.getConnection();
             PreparedStatement ps = c.prepareStatement("insert into company(id, name) values (?, ?)")) {
            ps.setObject(1, id);
            ps.setString(2, name);
            ps.executeUpdate();
            return id;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Transactional @SystemScoped
    public UUID user(UUID companyId, String email, String passwordOrNull, boolean admin, UUID managerOrNull) {
        AppUser u = new AppUser();
        u.companyId = companyId;
        u.email = email.trim().toLowerCase();
        u.name = email;
        u.isAdmin = admin;
        u.managerId = managerOrNull;
        u.passwordHash = passwordOrNull == null ? null : hasher.hash(passwordOrNull);
        u.status = passwordOrNull == null ? UserStatus.INVITED : UserStatus.ACTIVE;
        u.persist();
        return u.id;
    }

    /** Inserts a user with a fixed id (for @JwtSecurity "sub" claims, which must be constants). */
    @Transactional @SystemScoped
    public UUID userWithId(UUID id, UUID companyId, String email, String password, boolean admin) {
        em.createNativeQuery("insert into app_user(id, company_id, email, name, password_hash, is_admin, status) "
                        + "values (:id, :c, :e, :e, :p, :a, 'ACTIVE')")
                .setParameter("id", id).setParameter("c", companyId).setParameter("e", email)
                .setParameter("p", hasher.hash(password)).setParameter("a", admin)
                .executeUpdate();
        return id;
    }

    @Transactional @SystemScoped
    public void setUserStatus(UUID userId, UserStatus status) {
        AppUser u = AppUser.findById(userId);
        u.status = status;
    }

    @Transactional @SystemScoped
    public void suspend(UUID companyId) {
        Company c = Company.findById(companyId);
        c.status = CompanyStatus.SUSPENDED;
    }
}
