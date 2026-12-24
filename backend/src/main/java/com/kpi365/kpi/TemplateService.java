package com.kpi365.kpi;

import com.kpi365.audit.AuditService;
import com.kpi365.common.ApiException;
import com.kpi365.kpi.TemplateDtos.CreateTemplateRequest;
import com.kpi365.kpi.TemplateDtos.FieldView;
import com.kpi365.kpi.TemplateDtos.TemplateView;
import com.kpi365.security.CurrentPrincipal;
import com.kpi365.tenancy.TenantScoped;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import java.util.*;

/** Admin management of KPI templates. Every method is scoped to the caller's company. */
@ApplicationScoped
public class TemplateService {

    static final String ENTITY = "KPI_TEMPLATE";

    @Inject CurrentPrincipal principal;
    @Inject AuditService audit;

    @Transactional
    @TenantScoped
    public TemplateView create(CreateTemplateRequest req) {
        KpiTemplate t = new KpiTemplate();
        t.companyId = principal.requireCompanyId();
        t.familyId = UUID.randomUUID();
        t.name = req.name().trim();
        t.roleTitle = blankToNull(req.roleTitle());
        t.department = blankToNull(req.department());
        t.persist();
        record(t, "TEMPLATE_CREATED", null, snapshot(t));
        return view(t, true);
    }

    @Transactional
    @TenantScoped
    public List<TemplateView> list(TemplateStatus status) {
        UUID cid = principal.requireCompanyId();
        List<KpiTemplate> all = status == null
                ? KpiTemplate.list("companyId = ?1 order by lower(name), versionNo desc", cid)
                : KpiTemplate.list("companyId = ?1 and status = ?2 order by lower(name), versionNo desc", cid, status);
        return all.stream().map(t -> view(t, false)).toList();
    }

    @Transactional
    @TenantScoped
    public TemplateView get(UUID id) {
        return view(require(id), true);
    }

    /** Partial update of a draft: a key present with null clears roleTitle/department; rowVersion is required. */
    @Transactional
    @TenantScoped
    public TemplateView update(UUID id, Map<String, Object> patch) {
        KpiTemplate t = requireDraft(id);
        checkRowVersion(t, patch);
        Map<String, Object> before = snapshot(t);
        if (patch.containsKey("name")) {
            String name = patch.get("name") instanceof String s ? s.trim() : "";
            if (name.isEmpty() || name.length() > 120) {
                throw invalid("name", "must be 1–120 characters");
            }
            t.name = name;
        }
        if (patch.containsKey("roleTitle")) t.roleTitle = blankToNull(asString(patch.get("roleTitle")));
        if (patch.containsKey("department")) t.department = blankToNull(asString(patch.get("department")));
        t.refreshMatchKey();
        record(t, "TEMPLATE_UPDATED", before, snapshot(t));
        KpiTemplate.flush();
        return view(t, true);
    }

    @Transactional
    @TenantScoped
    public void delete(UUID id) {
        KpiTemplate t = requireDraft(id);
        record(t, "TEMPLATE_DELETED", snapshot(t), null);
        KpiField.delete("templateId", t.id);
        t.delete();
    }

    // ---- shared helpers (used by later tasks too) ----

    KpiTemplate require(UUID id) {
        KpiTemplate t = KpiTemplate.find("id = ?1 and companyId = ?2", id, principal.requireCompanyId()).firstResult();
        if (t == null) throw ApiException.notFound("TEMPLATE_NOT_FOUND", "No such template in this company");
        return t;
    }

    KpiTemplate requireDraft(UUID id) {
        KpiTemplate t = require(id);
        if (t.status != TemplateStatus.DRAFT) {
            throw ApiException.conflict("NOT_DRAFT", "Only draft templates can be changed; create a new version instead");
        }
        return t;
    }

    static void checkRowVersion(KpiTemplate t, Map<String, Object> body) {
        if (body == null || !(body.get("rowVersion") instanceof Number v)) {
            throw invalid("rowVersion", "is required");
        }
        if (t.rowVersion != v.intValue()) {
            throw ApiException.conflict("STALE_VERSION", "Someone else changed this template; reload and try again");
        }
    }

    static List<KpiField> fieldsOf(UUID templateId) {
        return KpiField.list("templateId = ?1 order by position", templateId);
    }

    TemplateView view(KpiTemplate t, boolean withFields) {
        List<KpiField> fields = fieldsOf(t.id);
        int total = fields.stream().mapToInt(f -> f.weight).sum();
        return new TemplateView(t.id, t.familyId, t.versionNo, t.name, t.roleTitle, t.department, t.status,
                t.publishedAt, t.rowVersion, total, withFields ? fields.stream().map(FieldView::of).toList() : null);
    }

    void record(KpiTemplate t, String action, Object before, Object after) {
        audit.record(t.companyId, AuditService.ACTOR_USER, principal.requireUserId(), ENTITY, t.id, action, before, after);
    }

    static Map<String, Object> snapshot(KpiTemplate t) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", t.name);
        m.put("roleTitle", t.roleTitle);
        m.put("department", t.department);
        m.put("status", t.status);
        m.put("versionNo", t.versionNo);
        return m;
    }

    static ApiException invalid(String field, String message) {
        return new ApiException(400, "VALIDATION_FAILED", field + " " + message,
                List.of(Map.of("field", field, "message", message)));
    }

    static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    static String asString(Object o) {
        return o == null ? null : o.toString();
    }
}
