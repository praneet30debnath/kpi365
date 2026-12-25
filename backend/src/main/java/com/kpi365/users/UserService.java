package com.kpi365.users;

import com.kpi365.audit.AuditService;
import com.kpi365.auth.InviteService;
import com.kpi365.auth.TokenService;
import com.kpi365.common.ApiException;
import com.kpi365.common.Emails;
import com.kpi365.security.CurrentPrincipal;
import com.kpi365.tenancy.TenantScoped;
import com.kpi365.users.UserDtos.CreateUserRequest;
import com.kpi365.users.UserDtos.UserView;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import java.util.*;

/** Admin management of a company's people. Every method is scoped to the caller's company. */
@ApplicationScoped
public class UserService {

    @Inject CurrentPrincipal principal;
    @Inject HierarchyValidator hierarchy;
    @Inject EmailRegistry emails;
    @Inject InviteService invites;
    @Inject TokenService tokens;
    @Inject AuditService audit;
    @Inject com.kpi365.review.ReviewLifecycle reviews;

    public boolean emailInUseAnywhere(String normalizedEmail) {
        return emails.inUseAnywhere(normalizedEmail);
    }

    @Transactional
    @TenantScoped
    public List<UserView> list(UserStatus status) {
        UUID cid = principal.requireCompanyId();
        List<AppUser> users = status == null
                ? AppUser.list("companyId = ?1 order by lower(name)", cid)
                : AppUser.list("companyId = ?1 and status = ?2 order by lower(name)", cid, status);
        return users.stream().map(this::view).toList();
    }

    @Transactional
    @TenantScoped
    public UserView get(UUID id) {
        return view(require(id));
    }

    @Transactional
    @TenantScoped
    public UserView create(CreateUserRequest req) {
        String email = Emails.normalize(req.email());
        if (!Emails.looksValid(email)) {
            throw new ApiException(400, "VALIDATION_FAILED", "Email is not valid",
                    List.of(Map.of("field", "email", "message", "must be a valid email")));
        }
        if (emailInUseAnywhere(email)) {
            throw ApiException.conflict("EMAIL_IN_USE", "That email address is already in use");
        }
        hierarchy.assertValidManager(null, req.managerId());

        AppUser u = new AppUser();
        u.companyId = principal.requireCompanyId();
        u.email = email;
        u.name = req.name().trim();
        u.roleTitle = blankToNull(req.roleTitle());
        u.department = blankToNull(req.department());
        u.managerId = req.managerId();
        u.isAdmin = Boolean.TRUE.equals(req.isAdmin());
        u.status = UserStatus.INVITED;
        u.persist();
        AppUser.flush(); // surface a unique-index collision here, as 409, not at commit

        invites.sendInvite(u);
        audit.record(u.companyId, AuditService.ACTOR_USER, principal.requireUserId(), "USER", u.id,
                "USER_CREATED", null, snapshot(u));
        return view(u);
    }

    /**
     * Partial update. A key present with null clears the field (managerId, roleTitle, department);
     * an absent key leaves it unchanged. {@code version} is required.
     */
    @Transactional
    @TenantScoped
    public UserView update(UUID id, Map<String, Object> patch) {
        if (patch == null || !(patch.get("version") instanceof Number version)) {
            throw new ApiException(400, "VALIDATION_FAILED", "version is required",
                    List.of(Map.of("field", "version", "message", "is required")));
        }
        AppUser u = require(id);
        if (u.version != version.intValue()) {
            throw ApiException.conflict("STALE_VERSION", "Someone else changed this person; reload and try again");
        }
        Map<String, Object> before = snapshot(u);

        if (patch.containsKey("name")) {
            String name = patch.get("name") instanceof String s ? s.trim() : "";
            if (name.isEmpty()) {
                throw new ApiException(400, "VALIDATION_FAILED", "name must not be blank",
                        List.of(Map.of("field", "name", "message", "must not be blank")));
            }
            u.name = name;
        }
        if (patch.containsKey("roleTitle")) u.roleTitle = blankToNull(asString(patch.get("roleTitle")));
        if (patch.containsKey("department")) u.department = blankToNull(asString(patch.get("department")));
        if (patch.containsKey("managerId")) {
            UUID managerId = asUuid(patch.get("managerId"));
            hierarchy.assertValidManager(u.id, managerId);
            u.managerId = managerId;
        }
        if (patch.containsKey("isAdmin")) {
            boolean makeAdmin = Boolean.TRUE.equals(patch.get("isAdmin"));
            if (!makeAdmin && u.id.equals(principal.requireUserId())) {
                throw ApiException.badRequest("CANNOT_DEMOTE_SELF", "You cannot remove your own admin access");
            }
            u.isAdmin = makeAdmin;
        }

        audit.record(u.companyId, AuditService.ACTOR_USER, principal.requireUserId(), "USER", u.id,
                "USER_UPDATED", before, snapshot(u));
        AppUser.flush(); // bump @Version now so the response carries the new value
        return view(u);
    }

    @Transactional
    @TenantScoped
    public void deactivate(UUID id) {
        if (id.equals(principal.requireUserId())) {
            throw ApiException.badRequest("CANNOT_DEACTIVATE_SELF", "You cannot deactivate yourself");
        }
        AppUser u = require(id);
        if (u.status == UserStatus.DEACTIVATED) return;
        Map<String, Object> before = Map.of("status", u.status);
        u.status = UserStatus.DEACTIVATED;
        tokens.revokeAllFor(u.id);
        reviews.onDeactivated(u.id);
        audit.record(u.companyId, AuditService.ACTOR_USER, principal.requireUserId(), "USER", u.id,
                "USER_DEACTIVATED", before, Map.of("status", u.status));
    }

    @Transactional
    @TenantScoped
    public void resendInvite(UUID id) {
        AppUser u = require(id);
        if (u.status != UserStatus.INVITED) {
            throw ApiException.badRequest("NOT_INVITED", "This person has already joined");
        }
        invites.sendInvite(u);
        audit.record(u.companyId, AuditService.ACTOR_USER, principal.requireUserId(), "USER", u.id,
                "INVITE_RESENT", null, null);
    }

    private AppUser require(UUID id) {
        AppUser u = AppUser.find("id = ?1 and companyId = ?2", id, principal.requireCompanyId()).firstResult();
        if (u == null) throw ApiException.notFound("USER_NOT_FOUND", "No such person in this company");
        return u;
    }

    private UserView view(AppUser u) {
        String managerName = null;
        if (u.managerId != null) {
            AppUser m = AppUser.find("id = ?1 and companyId = ?2", u.managerId, u.companyId).firstResult();
            managerName = m == null ? null : m.name;
        }
        long reports = AppUser.count("companyId = ?1 and managerId = ?2 and status <> ?3",
                u.companyId, u.id, UserStatus.DEACTIVATED);
        return new UserView(u.id, u.name, u.email, u.isAdmin, u.managerId, managerName, u.roleTitle, u.department,
                u.status, reports, u.version);
    }

    static Map<String, Object> snapshot(AppUser u) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", u.name);
        m.put("email", u.email);
        m.put("roleTitle", u.roleTitle);
        m.put("department", u.department);
        m.put("managerId", u.managerId);
        m.put("isAdmin", u.isAdmin);
        m.put("status", u.status);
        return m;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String asString(Object o) {
        return o == null ? null : o.toString();
    }

    private static UUID asUuid(Object o) {
        if (o == null) return null;
        try {
            return UUID.fromString(o.toString());
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("MANAGER_NOT_FOUND", "Manager not found in this company");
        }
    }
}
