package com.kpi365.review;

import com.kpi365.audit.AuditService;
import com.kpi365.common.ApiException;
import com.kpi365.common.Emails;
import com.kpi365.kpi.Direction;
import com.kpi365.kpi.FieldType;
import com.kpi365.kpi.KpiField;
import com.kpi365.kpi.scoring.ScoringException;
import com.kpi365.review.ReviewDtos.ReviewView;
import com.kpi365.security.CurrentPrincipal;
import com.kpi365.tenancy.TenantScoped;
import com.kpi365.users.AppUser;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

import static com.kpi365.review.ReviewSupport.checkRowVersion;

/** Per-employee targets for numeric KPIs and the employee's acknowledgement (spec §6, target window). */
@ApplicationScoped
public class TargetService {

    static final List<String> CSV_COLUMNS = List.of("employee_email", "field", "target");

    @Inject CurrentPrincipal principal;
    @Inject AuditService audit;
    @Inject ReviewReader reader;
    @Inject ReviewNotifier notifier;

    /**
     * The rater may set targets until the lock date; an Admin any time the cycle is open, giving a reason once the
     * lock date has passed. The review must still be DRAFT.
     */
    @Transactional
    @TenantScoped
    public ReviewView setTargets(UUID reviewId, Map<String, Object> body) {
        UUID me = principal.requireUserId();
        Review r = ReviewSupport.lockReview(reviewId, principal.requireCompanyId());
        boolean asAdmin = principal.isAdmin() && !me.equals(r.employeeId);
        if (!asAdmin && !me.equals(r.raterId)) {
            throw ApiException.forbidden("NOT_YOUR_REVIEW", "Only the rater or an Admin can set these targets");
        }
        checkRowVersion(r.rowVersion, body);
        ReviewCycle c = ReviewSupport.cycleOf(r);
        String reason = checkWindow(r, c, asAdmin, body == null ? null : body.get("reason"));

        if (!(body.get("targets") instanceof List<?> raw)) throw ReviewSupport.invalid("targets", "is required");
        Map<UUID, ReviewItem> items = itemsByField(r);
        Map<UUID, KpiField> fields = fieldsOf(r);
        Map<UUID, BigDecimal> wanted = new LinkedHashMap<>();
        for (Object o : raw) {
            Map<?, ?> m = o instanceof Map<?, ?> mm ? mm : Map.of();
            UUID fieldId = parseUuid(m.get("fieldId"));
            KpiField f = fieldId == null ? null : fields.get(fieldId);
            if (f == null || !items.containsKey(fieldId)) {
                throw ApiException.badRequest("UNKNOWN_FIELD", "That field is not part of this review");
            }
            if (f.type != FieldType.NUMERIC) {
                throw new ApiException(400, "NOT_NUMERIC_FIELD", "Only numeric KPIs have targets",
                        List.of(Map.of("fieldId", f.id.toString())));
            }
            BigDecimal target;
            try {
                target = ReviewSupport.number(m.get("target"));
            } catch (IllegalArgumentException e) {
                throw new ApiException(400, "INVALID_NUMBER", "Target " + e.getMessage(),
                        List.of(Map.of("fieldId", f.id.toString())));
            }
            checkScorable(f, target);
            wanted.put(fieldId, target);
        }
        apply(r, items, fields, wanted, reason, "API");
        Review.flush();
        return reader.viewFor(r);
    }

    /** Recorded once; never required for anything later (spec: non-blocking). */
    @Transactional
    @TenantScoped
    public ReviewView acknowledge(UUID reviewId) {
        Review r = ReviewSupport.lockReview(reviewId, principal.requireCompanyId());
        if (!principal.requireUserId().equals(r.employeeId)) throw ReviewReader.notFound();
        if (r.targetsAcknowledgedAt == null && r.state != ReviewState.CANCELLED) {
            Instant now = Instant.now();
            // a plain update, so the rater's or Admin's open form (same rowVersion) stays valid
            Review.getEntityManager().createNativeQuery("update review set targets_acknowledged_at = :t where id = :id")
                    .setParameter("t", now).setParameter("id", r.id).executeUpdate();
            Review.getEntityManager().refresh(r);
            audit.record(r.companyId, AuditService.ACTOR_USER, r.employeeId, "REVIEW", r.id, "TARGETS_ACKNOWLEDGED",
                    null, Map.of("at", now.toString()));
        }
        return reader.viewFor(r);
    }

    /** Admin upload of employee_email, field, target. Every row is checked before anything is saved. */
    @Transactional
    @TenantScoped
    public int importCsv(UUID cycleId, byte[] body, String reasonParam) {
        UUID cid = principal.requireCompanyId();
        ReviewCycle c = ReviewCycle.find("id = ?1 and companyId = ?2", cycleId, cid).firstResult();
        if (c == null) throw ApiException.notFound("CYCLE_NOT_FOUND", "No such cycle in this company");
        CycleService.requireOpen(c);
        String reason = ReviewSupport.today().isAfter(c.targetLockDate) ? requireReason(reasonParam) : null;
        List<ReviewCsv.Row> rows = ReviewCsv.read(body, CSV_COLUMNS);

        record Change(Review review, UUID fieldId, BigDecimal target) {}
        List<Map<String, Object>> errors = new ArrayList<>();
        List<Change> changes = new ArrayList<>();
        Map<String, Review> reviewByEmail = new HashMap<>();
        Map<UUID, Map<String, KpiField>> fieldsByName = new HashMap<>();
        UUID me = principal.requireUserId();
        for (ReviewCsv.Row row : rows) {
            String email = row.get("employee_email") == null ? null : Emails.normalize(row.get("employee_email"));
            Review r = email == null ? null : reviewByEmail.computeIfAbsent(email, e -> reviewFor(c, e));
            if (r == null) {
                errors.add(ReviewCsv.error(row.number(), "employee_email", "no review in this cycle for that email"));
                continue;
            }
            if (r.employeeId.equals(me)) {
                errors.add(ReviewCsv.error(row.number(), "employee_email", "you cannot set your own targets"));
                continue;
            }
            if (r.state != ReviewState.DRAFT) {
                errors.add(ReviewCsv.error(row.number(), "employee_email", "this review was already submitted"));
                continue;
            }
            String name = row.get("field") == null ? "" : row.get("field").toLowerCase(Locale.ROOT);
            KpiField f = r.templateId == null ? null : fieldsByName.computeIfAbsent(r.templateId, TargetService::byName).get(name);
            if (f == null) {
                errors.add(ReviewCsv.error(row.number(), "field", "no field with that name on this employee's KPIs"));
                continue;
            }
            if (f.type != FieldType.NUMERIC) {
                errors.add(ReviewCsv.error(row.number(), "field", "'" + f.name + "' is not a numeric KPI"));
                continue;
            }
            try {
                BigDecimal target = ReviewSupport.number(row.get("target"));
                if (target == null) throw new IllegalArgumentException("is required");
                checkScorable(f, target);
                changes.add(new Change(r, f.id, target));
            } catch (IllegalArgumentException e) {
                errors.add(ReviewCsv.error(row.number(), "target", "target " + e.getMessage()));
            } catch (ScoringException e) {
                errors.add(ReviewCsv.error(row.number(), "target", e.getMessage()));
            }
        }
        if (!errors.isEmpty()) throw ReviewCsv.invalid(errors);

        Map<Review, Map<UUID, BigDecimal>> byReview = new LinkedHashMap<>();
        for (Change ch : changes) byReview.computeIfAbsent(ch.review(), k -> new LinkedHashMap<>()).put(ch.fieldId(), ch.target());
        for (Map.Entry<Review, Map<UUID, BigDecimal>> e : byReview.entrySet()) {
            Review r = ReviewSupport.lockReview(e.getKey().id, cid);
            if (r.state != ReviewState.DRAFT) throw ApiException.conflict("INVALID_TRANSITION", "A review changed meanwhile; try again");
            apply(r, itemsByField(r), fieldsOf(r), e.getValue(), reason, "CSV");
        }
        return changes.size();
    }

    // --- helpers ---

    private void apply(Review r, Map<UUID, ReviewItem> items, Map<UUID, KpiField> fields, Map<UUID, BigDecimal> wanted,
                       String reason, String source) {
        Map<String, Object> before = new LinkedHashMap<>();
        Map<String, Object> after = new LinkedHashMap<>();
        for (Map.Entry<UUID, BigDecimal> e : wanted.entrySet()) {
            ReviewItem i = items.get(e.getKey());
            before.put(e.getKey().toString(), i.target);
            i.target = e.getValue();
            i.score = ReviewScoring.scoreOf(fields.get(i.fieldId), i);
            after.put(e.getKey().toString(), i.target);
        }
        Map<String, Object> afterJson = new LinkedHashMap<>();
        afterJson.put("targets", after);
        afterJson.put("source", source);
        if (reason != null) afterJson.put("reason", reason);
        audit.record(r.companyId, AuditService.ACTOR_USER, principal.requireUserId(), "REVIEW", r.id, "TARGETS_SET",
                Map.of("targets", before), afterJson);
        ReviewSupport.touch(r);
        notifier.targetsSet(r);
    }

    /** @return the reason when one is needed (Admin after the lock date), else null */
    private String checkWindow(Review r, ReviewCycle c, boolean asAdmin, Object reason) {
        CycleService.requireOpen(c);
        if (r.state != ReviewState.DRAFT) {
            throw ApiException.conflict("INVALID_TRANSITION", "Targets can only change before the review is submitted");
        }
        boolean locked = ReviewSupport.today().isAfter(c.targetLockDate);
        if (!locked) return null;
        if (!asAdmin) throw ApiException.conflict("TARGETS_LOCKED", "Targets are locked; ask an Admin to change them");
        return requireReason(reason);
    }

    private static String requireReason(Object reason) {
        String s = reason instanceof String v ? v.trim() : "";
        if (s.isEmpty() || s.length() > 2000) {
            throw ApiException.badRequest("REASON_REQUIRED", "Targets are locked; give a reason for the change");
        }
        return s;
    }

    /** A target the scoring engine can never use (0 for higher-is-better) is refused now, not at rating time. */
    private static void checkScorable(KpiField f, BigDecimal target) {
        if (target != null && target.signum() == 0 && f.direction != Direction.LOWER_BETTER) {
            throw new ScoringException("TARGET_NOT_POSITIVE", "Target must be greater than 0", f.id);
        }
    }

    private Review reviewFor(ReviewCycle c, String email) {
        AppUser u = AppUser.find("companyId = ?1 and email = ?2", c.companyId, email).firstResult();
        return u == null ? null : Review.find("cycleId = ?1 and employeeId = ?2", c.id, u.id).firstResult();
    }

    private static Map<String, KpiField> byName(UUID templateId) {
        Map<String, KpiField> m = new HashMap<>();
        KpiField.<KpiField>list("templateId", templateId).forEach(f -> m.put(f.name.trim().toLowerCase(Locale.ROOT), f));
        return m;
    }

    static Map<UUID, ReviewItem> itemsByField(Review r) {
        Map<UUID, ReviewItem> m = new HashMap<>();
        ReviewItem.<ReviewItem>list("reviewId", r.id).forEach(i -> m.put(i.fieldId, i));
        return m;
    }

    static Map<UUID, KpiField> fieldsOf(Review r) {
        Map<UUID, KpiField> m = new HashMap<>();
        if (r.templateId != null) KpiField.<KpiField>list("templateId", r.templateId).forEach(f -> m.put(f.id, f));
        return m;
    }

    private static UUID parseUuid(Object v) {
        try {
            return v instanceof String s ? UUID.fromString(s) : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
