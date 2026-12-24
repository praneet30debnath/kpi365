package com.kpi365.platform;

import com.kpi365.audit.AuditService;
import com.kpi365.auth.InviteService;
import com.kpi365.auth.RefreshToken;
import com.kpi365.common.ApiException;
import com.kpi365.common.Emails;
import com.kpi365.company.Company;
import com.kpi365.company.CompanyStatus;
import com.kpi365.platform.PlatformDtos.AdminView;
import com.kpi365.platform.PlatformDtos.CompanySummary;
import com.kpi365.platform.PlatformDtos.CreatedCompany;
import com.kpi365.security.CurrentPrincipal;
import com.kpi365.tenancy.SystemScoped;
import com.kpi365.users.AppUser;
import com.kpi365.users.EmailRegistry;
import com.kpi365.users.UserStatus;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Platform-owner operations. Cross-tenant by design, hence @SystemScoped throughout. */
@ApplicationScoped
public class CompanyService {

    @Inject EntityManager em;
    @Inject EmailRegistry emails;
    @Inject InviteService invites;
    @Inject AuditService audit;
    @Inject CurrentPrincipal principal;

    @Transactional
    @SystemScoped
    public CreatedCompany create(String name, String adminName, String adminEmail) {
        String email = Emails.normalize(adminEmail);
        if (!Emails.looksValid(email)) {
            throw new ApiException(400, "VALIDATION_FAILED", "Admin email is not valid",
                    List.of(Map.of("field", "adminEmail", "message", "must be a valid email")));
        }
        if (emails.inUseAnywhere(email)) {
            throw ApiException.conflict("EMAIL_IN_USE", "That email address is already in use");
        }

        Company company = new Company();
        company.name = name.trim();
        company.persist();

        AppUser adminUser = new AppUser();
        adminUser.companyId = company.id;
        adminUser.email = email;
        adminUser.name = adminName.trim();
        adminUser.isAdmin = true;
        adminUser.status = UserStatus.INVITED;
        adminUser.persist();
        AppUser.flush(); // surface a unique-index collision here, as 409, not at commit

        invites.sendInvite(adminUser);
        audit.record(company.id, AuditService.ACTOR_PLATFORM, principal.requireUserId(), "COMPANY", company.id,
                "COMPANY_CREATED", null, Map.of("name", company.name, "adminEmail", email));

        return new CreatedCompany(company.id, company.name, company.status,
                new AdminView(adminUser.id, adminUser.email, adminUser.status));
    }

    @Transactional
    @SystemScoped
    public List<CompanySummary> list() {
        List<Object[]> rows = em.createQuery("""
                select c, (select count(u) from AppUser u where u.companyId = c.id)
                from Company c order by lower(c.name)
                """, Object[].class).getResultList();
        return rows.stream().map(r -> {
            Company c = (Company) r[0];
            return new CompanySummary(c.id, c.name, c.status, (Long) r[1], c.createdAt);
        }).toList();
    }

    @Transactional
    @SystemScoped
    public void suspend(UUID companyId) {
        Company c = require(companyId);
        CompanyStatus before = c.status;
        c.status = CompanyStatus.SUSPENDED;
        RefreshToken.update("revokedAt = ?1 where revokedAt is null and subjectId in "
                + "(select u.id from AppUser u where u.companyId = ?2)", Instant.now(), companyId);
        audit.record(companyId, AuditService.ACTOR_PLATFORM, principal.requireUserId(), "COMPANY", companyId,
                "COMPANY_SUSPENDED", Map.of("status", before), Map.of("status", c.status));
    }

    @Transactional
    @SystemScoped
    public void reactivate(UUID companyId) {
        Company c = require(companyId);
        CompanyStatus before = c.status;
        c.status = CompanyStatus.ACTIVE;
        audit.record(companyId, AuditService.ACTOR_PLATFORM, principal.requireUserId(), "COMPANY", companyId,
                "COMPANY_REACTIVATED", Map.of("status", before), Map.of("status", c.status));
    }

    /** The remedy when a company has no eligible Admin (spec §6.1). */
    @Transactional
    @SystemScoped
    public void grantAdmin(UUID companyId, UUID userId) {
        require(companyId);
        AppUser u = AppUser.find("id = ?1 and companyId = ?2", userId, companyId).firstResult();
        if (u == null) throw ApiException.notFound("USER_NOT_FOUND", "No such user in this company");
        boolean before = u.isAdmin;
        u.isAdmin = true;
        audit.record(companyId, AuditService.ACTOR_PLATFORM, principal.requireUserId(), "USER", userId,
                "ADMIN_GRANTED", Map.of("isAdmin", before), Map.of("isAdmin", true));
    }

    private static Company require(UUID companyId) {
        Company c = Company.findById(companyId);
        if (c == null) throw ApiException.notFound("COMPANY_NOT_FOUND", "No such company");
        return c;
    }
}
