package com.kpi365.company;

import com.kpi365.audit.AuditService;
import com.kpi365.common.ApiException;
import com.kpi365.security.CurrentPrincipal;
import com.kpi365.tenancy.TenantScoped;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.LockModeType;
import jakarta.transaction.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Workflow settings an Admin controls for their own company (spec §5: approval levels, challenge window). */
@ApplicationScoped
public class CompanySettingsService {

    public record SettingsView(int approvalLevels, int challengeWindowDays) {}

    @Inject CurrentPrincipal principal;
    @Inject AuditService audit;

    @Transactional
    @TenantScoped
    public SettingsView get() {
        return view(require(false));
    }

    /** Absent keys stay unchanged. */
    @Transactional
    @TenantScoped
    public SettingsView update(Map<String, Object> patch) {
        if (patch == null) patch = Map.of();
        List<Object> problems = new ArrayList<>();
        Integer levels = wholeNumber(patch, "approvalLevels", 0, 3, problems);
        Integer window = wholeNumber(patch, "challengeWindowDays", 1, 60, problems);
        if (!problems.isEmpty()) throw new ApiException(400, "VALIDATION_FAILED", "Request is invalid", problems);

        Company c = require(true);
        SettingsView before = view(c);
        if (levels != null) c.approvalLevels = levels;
        if (window != null) c.challengeWindowDays = window;
        SettingsView after = view(c);
        audit.record(c.id, AuditService.ACTOR_USER, principal.requireUserId(), "COMPANY", c.id,
                "COMPANY_SETTINGS_UPDATED", before, after);
        return after;
    }

    private Company require(boolean forUpdate) {
        Company c = forUpdate
                ? Company.findById(principal.requireCompanyId(), LockModeType.PESSIMISTIC_WRITE)
                : Company.findById(principal.requireCompanyId());
        if (c == null) throw ApiException.notFound("COMPANY_NOT_FOUND", "Company not found");
        return c;
    }

    private static Integer wholeNumber(Map<String, Object> patch, String key, int min, int max, List<Object> problems) {
        if (!patch.containsKey(key)) return null;
        Object v = patch.get(key);
        if (v instanceof Number n && n.doubleValue() == Math.rint(n.doubleValue())
                && n.doubleValue() >= min && n.doubleValue() <= max) {
            return n.intValue();
        }
        problems.add(Map.of("field", key, "message", "must be a whole number from " + min + " to " + max));
        return null;
    }

    private static SettingsView view(Company c) {
        return new SettingsView(c.approvalLevels, c.challengeWindowDays);
    }
}
