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
        KpiTemplate.flush();
    }

    static final int MAX_FIELDS = 30;

    /**
     * Replaces every field of a draft, in the given order. All problems are collected and reported together.
     * Weights need not total 100 yet; that is enforced when publishing.
     */
    @Transactional
    @TenantScoped
    @SuppressWarnings("unchecked")
    public TemplateView replaceFields(UUID id, Map<String, Object> body) {
        KpiTemplate t = requireDraft(id);
        checkRowVersion(t, body);
        if (!(body.get("fields") instanceof List<?> raw)) throw invalid("fields", "is required");

        List<Map<String, Object>> errors = new ArrayList<>();
        if (raw.size() > MAX_FIELDS) {
            errors.add(fieldError(-1, "fields", "at most " + MAX_FIELDS + " fields"));
        }
        List<KpiField> parsed = new ArrayList<>();
        for (int i = 0; i < raw.size(); i++) {
            Map<String, Object> in = raw.get(i) instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
            parsed.add(parseField(t, i, in, errors));
        }
        if (!errors.isEmpty()) {
            throw new ApiException(400, "VALIDATION_FAILED", "Some fields are invalid", new ArrayList<>(errors));
        }

        int before = fieldsOf(t.id).size();
        KpiField.delete("templateId", t.id);
        KpiField.flush();
        parsed.forEach(f -> f.persist());
        // fields live in another table: bump the template so concurrent edits of the draft conflict
        KpiTemplate.update("rowVersion = rowVersion + 1 where id = ?1", t.id);
        int total = parsed.stream().mapToInt(f -> f.weight).sum();
        record(t, "TEMPLATE_FIELDS_REPLACED", Map.of("count", before), Map.of("count", parsed.size(), "weightTotal", total));
        KpiTemplate.getEntityManager().refresh(t);
        return view(t, true);
    }

    private KpiField parseField(KpiTemplate t, int index, Map<String, Object> in, List<Map<String, Object>> errors) {
        KpiField f = new KpiField();
        f.companyId = t.companyId;
        f.templateId = t.id;
        f.position = index;

        String name = asString(in.get("name"));
        f.name = name == null ? "" : name.trim();
        if (f.name.isEmpty() || f.name.length() > 120) errors.add(fieldError(index, "name", "must be 1–120 characters"));
        f.description = blankToNull(asString(in.get("description")));

        f.type = parseEnum(FieldType.class, in.get("type"));
        if (f.type == null) errors.add(fieldError(index, "type", "must be RATING_1_5, YES_NO or NUMERIC"));

        if (in.get("weight") instanceof Number w && w.doubleValue() == w.intValue() && w.intValue() >= 1 && w.intValue() <= 100) {
            f.weight = w.intValue();
        } else {
            errors.add(fieldError(index, "weight", "must be a whole number from 1 to 100"));
        }

        boolean hasUnit = in.get("unit") != null, hasLabel = in.get("unitLabel") != null;
        boolean hasDirection = in.get("direction") != null, hasBands = in.get("bands") != null;

        if (f.type == FieldType.NUMERIC) {
            f.unit = parseEnum(Unit.class, in.get("unit"));
            if (f.unit == null) errors.add(fieldError(index, "unit", "is required for numeric fields (INR, PERCENT, COUNT, HOURS, CUSTOM)"));
            f.unitLabel = blankToNull(asString(in.get("unitLabel")));
            if (f.unit == Unit.CUSTOM && f.unitLabel == null) errors.add(fieldError(index, "unitLabel", "is required for a custom unit"));
            if (f.unit != Unit.CUSTOM) f.unitLabel = null;

            f.direction = hasDirection ? parseEnum(Direction.class, in.get("direction")) : Direction.HIGHER_BETTER;
            if (f.direction == null) errors.add(fieldError(index, "direction", "must be HIGHER_BETTER or LOWER_BETTER"));

            com.kpi365.kpi.scoring.Bands bands = hasBands ? parseBands(in.get("bands")) : com.kpi365.kpi.scoring.Bands.DEFAULT;
            if (bands == null) {
                errors.add(fieldError(index, "bands", "must have numeric min5, min4, min3 and min2"));
            } else if (!bands.problems().isEmpty()) {
                errors.add(fieldError(index, "bands", String.join("; ", bands.problems())));
            } else {
                f.setBands(bands);
            }
        } else if (f.type != null) {
            for (String k : List.of("unit", "unitLabel", "direction", "bands")) {
                boolean present = switch (k) {
                    case "unit" -> hasUnit;
                    case "unitLabel" -> hasLabel;
                    case "direction" -> hasDirection;
                    default -> hasBands;
                };
                if (present) errors.add(fieldError(index, k, "only applies to numeric fields"));
            }
        }
        return f;
    }

    private static com.kpi365.kpi.scoring.Bands parseBands(Object o) {
        if (!(o instanceof Map<?, ?> m)) return null;
        java.math.BigDecimal[] v = new java.math.BigDecimal[4];
        String[] keys = {"min5", "min4", "min3", "min2"};
        for (int i = 0; i < 4; i++) {
            Object x = m.get(keys[i]);
            if (x instanceof Number n) {
                v[i] = new java.math.BigDecimal(n.toString());
            } else if (x != null) {
                return null;
            }
        }
        return new com.kpi365.kpi.scoring.Bands(v[0], v[1], v[2], v[3]);
    }

    private static <E extends Enum<E>> E parseEnum(Class<E> type, Object o) {
        if (o == null) return null;
        try {
            return Enum.valueOf(type, o.toString().trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static Map<String, Object> fieldError(int index, String field, String message) {
        Map<String, Object> m = new LinkedHashMap<>();
        if (index >= 0) m.put("index", index);
        m.put("field", field);
        m.put("message", message);
        return m;
    }

    /**
     * Publishes a draft. Needs at least one field and weights totalling exactly 100. Any earlier published version
     * of the same family is archived; another family already published for the same role/department is a conflict.
     */
    @Transactional
    @TenantScoped
    public TemplateView publish(UUID id, Map<String, Object> body) {
        KpiTemplate t = requireDraft(id);
        checkRowVersion(t, body);
        List<KpiField> fields = fieldsOf(t.id);
        int total = fields.stream().mapToInt(f -> f.weight).sum();
        List<Object> problems = new ArrayList<>();
        if (fields.isEmpty()) problems.add("add at least one field");
        if (total != 100) problems.add("weights add up to " + total + ", need 100");
        if (!problems.isEmpty()) {
            throw new ApiException(400, "NOT_PUBLISHABLE", "This template can't be published yet", problems);
        }

        t.refreshMatchKey();
        KpiTemplate clash = KpiTemplate.find("companyId = ?1 and matchKey = ?2 and status = ?3 and familyId <> ?4",
                t.companyId, t.matchKey, TemplateStatus.PUBLISHED, t.familyId).firstResult();
        if (clash != null) throw keyConflict(clash);

        KpiTemplate.update("status = ?1 where familyId = ?2 and status = ?3 and id <> ?4",
                TemplateStatus.ARCHIVED, t.familyId, TemplateStatus.PUBLISHED, t.id);
        KpiTemplate.flush();
        t.status = TemplateStatus.PUBLISHED;
        t.publishedAt = java.time.Instant.now();
        KpiTemplate.flush(); // a concurrent publish for the same key fails here (mapped to TEMPLATE_KEY_CONFLICT)
        record(t, "TEMPLATE_PUBLISHED", Map.of("status", TemplateStatus.DRAFT), snapshot(t));
        return view(t, true);
    }

    /** Starts the next version of a published template as a draft copy (same family, all fields copied). */
    @Transactional
    @TenantScoped
    public TemplateView newVersion(UUID id) {
        KpiTemplate src = requireForUpdate(id);
        if (src.status != TemplateStatus.PUBLISHED) {
            throw ApiException.conflict("NOT_PUBLISHED", "Only a published template can get a new version");
        }
        if (KpiTemplate.count("familyId = ?1 and status = ?2", src.familyId, TemplateStatus.DRAFT) > 0) {
            throw ApiException.conflict("DRAFT_EXISTS", "This template already has a draft version");
        }
        Integer maxVersion = KpiTemplate.getEntityManager()
                .createQuery("select max(t.versionNo) from KpiTemplate t where t.familyId = :f", Integer.class)
                .setParameter("f", src.familyId).getSingleResult();

        KpiTemplate t = new KpiTemplate();
        t.companyId = src.companyId;
        t.familyId = src.familyId;
        t.versionNo = (maxVersion == null ? src.versionNo : maxVersion) + 1;
        t.name = src.name;
        t.roleTitle = src.roleTitle;
        t.department = src.department;
        t.persist();
        for (KpiField f : fieldsOf(src.id)) {
            KpiField c = new KpiField();
            c.companyId = f.companyId;
            c.templateId = t.id;
            c.position = f.position;
            c.name = f.name;
            c.description = f.description;
            c.type = f.type;
            c.unit = f.unit;
            c.unitLabel = f.unitLabel;
            c.weight = f.weight;
            c.direction = f.direction;
            c.setBands(f.bands());
            c.persist();
        }
        KpiTemplate.flush();
        record(t, "TEMPLATE_VERSION_CREATED", Map.of("fromVersion", src.versionNo), snapshot(t));
        return view(t, true);
    }

    @Transactional
    @TenantScoped
    public void archive(UUID id) {
        KpiTemplate t = requireForUpdate(id);
        if (t.status != TemplateStatus.PUBLISHED) {
            throw ApiException.conflict("NOT_PUBLISHED", "Only a published template can be archived");
        }
        t.status = TemplateStatus.ARCHIVED;
        record(t, "TEMPLATE_ARCHIVED", Map.of("status", TemplateStatus.PUBLISHED), snapshot(t));
        KpiTemplate.flush();
    }

    static ApiException keyConflict(KpiTemplate clash) {
        return ApiException.conflict("TEMPLATE_KEY_CONFLICT", "Template \"" + clash.name + "\" (v" + clash.versionNo
                + ") is already published for this role and department; archive it or edit that one instead");
    }

    @Inject TemplateResolver resolver;

    /** Every non-deactivated person in the company and the published template that applies to them (or none). */
    @Transactional
    @TenantScoped
    public List<TemplateDtos.CoverageRow> coverage() {
        Map<String, KpiTemplate> byKey = resolver.publishedByKey();
        List<com.kpi365.users.AppUser> users = com.kpi365.users.AppUser.list(
                "companyId = ?1 and status <> ?2 order by lower(name)",
                principal.requireCompanyId(), com.kpi365.users.UserStatus.DEACTIVATED);
        return users.stream().map(u -> {
            KpiTemplate t = TemplateResolver.pick(byKey, u.roleTitle, u.department);
            return new TemplateDtos.CoverageRow(u.id, u.name, u.roleTitle, u.department,
                    TemplateResolver.idOf(t), t == null ? null : t.name);
        }).toList();
    }

    /**
     * Scores sample marks against a template (any status), so an Admin can check bands before publishing.
     * Every field needs a mark; weights must total 100.
     */
    @Transactional
    @TenantScoped
    @SuppressWarnings("unchecked")
    public TemplateDtos.PreviewResult previewScore(UUID id, Map<String, Object> body) {
        KpiTemplate t = require(id);
        List<KpiField> fields = fieldsOf(t.id);
        int total = fields.stream().mapToInt(f -> f.weight).sum();
        if (fields.isEmpty() || total != 100) {
            throw new ApiException(400, "NOT_PUBLISHABLE", "Weights must add up to 100 to preview a score",
                    List.of("weights add up to " + total + ", need 100"));
        }
        Map<String, Object> inputs = body != null && body.get("inputs") instanceof Map<?, ?> m
                ? (Map<String, Object>) m : Map.of();

        List<String> missing = fields.stream().filter(f -> !(inputs.get(f.id.toString()) instanceof Map))
                .map(f -> f.name).toList();
        if (!missing.isEmpty()) {
            throw new ApiException(400, "INPUT_MISSING", "Missing marks for: " + String.join(", ", missing),
                    new ArrayList<>(missing));
        }

        Map<com.kpi365.kpi.scoring.FieldDef, Integer> scores = new LinkedHashMap<>();
        List<TemplateDtos.PreviewField> out = new ArrayList<>();
        for (KpiField f : fields) {
            com.kpi365.kpi.scoring.FieldDef def = f.toDef();
            com.kpi365.kpi.scoring.FieldInput in = toInput((Map<String, Object>) inputs.get(f.id.toString()));
            int score = com.kpi365.kpi.scoring.ScoreCalculator.fieldScore(def, in);
            java.math.BigDecimal achievement = f.type == FieldType.NUMERIC
                    ? TemplateDtos.FieldView.plain(com.kpi365.kpi.scoring.ScoreCalculator.achievementPercent(def, in.actual(), in.target()))
                    : null;
            scores.put(def, score);
            out.add(new TemplateDtos.PreviewField(f.id, f.name, achievement, score));
        }
        return new TemplateDtos.PreviewResult(out, com.kpi365.kpi.scoring.ScoreCalculator.finalScore(scores));
    }

    private static com.kpi365.kpi.scoring.FieldInput toInput(Map<String, Object> m) {
        Integer rating = m.get("rating") instanceof Number n ? n.intValue() : null;
        Boolean yes = m.get("yes") instanceof Boolean b ? b : null;
        java.math.BigDecimal actual = m.get("actual") instanceof Number n ? new java.math.BigDecimal(n.toString()) : null;
        java.math.BigDecimal target = m.get("target") instanceof Number n ? new java.math.BigDecimal(n.toString()) : null;
        return new com.kpi365.kpi.scoring.FieldInput(rating, yes, actual, target);
    }

    // ---- shared helpers (used by later tasks too) ----

    KpiTemplate require(UUID id) {
        KpiTemplate t = KpiTemplate.find("id = ?1 and companyId = ?2", id, principal.requireCompanyId()).firstResult();
        if (t == null) throw ApiException.notFound("TEMPLATE_NOT_FOUND", "No such template in this company");
        return t;
    }

    /** Loads the template with a row lock (SELECT ... FOR UPDATE), so a concurrent publish/edit waits its turn. */
    KpiTemplate requireForUpdate(UUID id) {
        KpiTemplate t = KpiTemplate.<KpiTemplate>find("id = ?1 and companyId = ?2", id, principal.requireCompanyId())
                .withLock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE).firstResult();
        if (t == null) throw ApiException.notFound("TEMPLATE_NOT_FOUND", "No such template in this company");
        return t;
    }

    /** Draft check after taking the row lock: the status seen here cannot change until this transaction ends. */
    KpiTemplate requireDraft(UUID id) {
        KpiTemplate t = requireForUpdate(id);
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
