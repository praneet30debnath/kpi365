package com.kpi365.kpi;

import com.kpi365.security.CurrentPrincipal;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Which published template applies to an employee (spec §5.2): role + department, then role only, then department
 * only, then the company default (no role, no department). Matching ignores case and surrounding spaces.
 */
@ApplicationScoped
public class TemplateResolver {

    @Inject CurrentPrincipal principal;

    /** Runs in the caller's tenant-scoped transaction. */
    @Transactional(Transactional.TxType.MANDATORY)
    public Optional<KpiTemplate> resolve(String roleTitle, String department) {
        return Optional.ofNullable(pick(publishedByKey(), roleTitle, department));
    }

    /** All published templates of the caller's company, keyed by match key. Load once when resolving many people. */
    @Transactional(Transactional.TxType.MANDATORY)
    public Map<String, KpiTemplate> publishedByKey() {
        List<KpiTemplate> published = KpiTemplate.list("companyId = ?1 and status = ?2",
                principal.requireCompanyId(), TemplateStatus.PUBLISHED);
        Map<String, KpiTemplate> byKey = new HashMap<>();
        published.forEach(t -> byKey.put(t.matchKey, t));
        return byKey;
    }

    public static KpiTemplate pick(Map<String, KpiTemplate> byKey, String roleTitle, String department) {
        String role = KpiTemplate.matchKey(roleTitle, null).replace("|", "");
        String dept = KpiTemplate.matchKey(null, department).replace("|", "");
        for (String key : List.of(role + "|" + dept, role + "|", "|" + dept, "|")) {
            if ((key.startsWith("|") || !role.isEmpty()) && (key.endsWith("|") || !dept.isEmpty())) {
                KpiTemplate t = byKey.get(key);
                if (t != null) return t;
            }
        }
        return null;
    }

    public static UUID idOf(KpiTemplate t) {
        return t == null ? null : t.id;
    }
}
