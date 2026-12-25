package com.kpi365.review;

import com.kpi365.audit.AuditService;
import com.kpi365.common.ApiException;
import com.kpi365.common.Emails;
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
import java.util.*;

import static com.kpi365.review.ReviewSupport.checkRowVersion;

/** The rater's marks (ratings, yes/no, actuals) and their scores. Scores are always computed here, never sent in. */
@ApplicationScoped
public class MarkService {

    static final List<String> CSV_COLUMNS = List.of("employee_email", "field", "value");
    static final int MAX_COMMENT = 2000;

    @Inject CurrentPrincipal principal;
    @Inject AuditService audit;
    @Inject ReviewReader reader;

    /** Partial save: only the keys sent change ({@code rating}, {@code yes}, {@code actual}, {@code comment}). */
    @Transactional
    @TenantScoped
    public ReviewView save(UUID reviewId, Map<String, Object> body) {
        Review r = ReviewSupport.lockReview(reviewId, principal.requireCompanyId());
        requireRater(r);
        checkRowVersion(r.rowVersion, body);
        requireEditable(r);
        if (!(body.get("items") instanceof List<?> raw)) throw ReviewSupport.invalid("items", "is required");
        applyMarks(r, raw, "MARKS_SAVED");
        Review.flush();
        return reader.viewFor(r);
    }

    /**
     * Applies item changes, rescoring every touched item and the review's final score. Shared with dispute
     * revision. The caller has locked the review and checked who may do this.
     */
    void applyMarks(Review r, List<?> raw, String auditAction) {
        Map<UUID, ReviewItem> items = TargetService.itemsByField(r);
        Map<UUID, KpiField> fields = TargetService.fieldsOf(r);
        Map<String, Object> before = new LinkedHashMap<>();
        Map<String, Object> after = new LinkedHashMap<>();
        for (Object o : raw) {
            Map<?, ?> m = o instanceof Map<?, ?> mm ? mm : Map.of();
            UUID fieldId = parseUuid(m.get("fieldId"));
            ReviewItem i = fieldId == null ? null : items.get(fieldId);
            if (i == null) throw ApiException.badRequest("UNKNOWN_FIELD", "That field is not part of this review");
            KpiField f = fields.get(fieldId);
            before.put(fieldId.toString(), snapshot(i));
            switch (f.type) {
                case RATING_1_5 -> { if (m.containsKey("rating")) i.rating = wholeRating(f, m.get("rating")); }
                case YES_NO -> { if (m.containsKey("yes")) i.yesNo = yes(f, m.get("yes")); }
                case NUMERIC -> {
                    if (m.containsKey("actual")) {
                        try {
                            i.actual = ReviewSupport.number(m.get("actual"));
                        } catch (IllegalArgumentException e) {
                            throw new ApiException(400, "INVALID_NUMBER", "Actual " + e.getMessage(),
                                    List.of(Map.of("fieldId", f.id.toString())));
                        }
                        if (i.actual != null && i.target == null) {
                            throw new ScoringException("INPUT_MISSING", "Set a target before entering the actual", f.id);
                        }
                    }
                }
            }
            if (m.containsKey("comment")) i.comment = comment(m.get("comment"));
            i.score = ReviewScoring.scoreOf(f, i);
            after.put(fieldId.toString(), snapshot(i));
        }
        r.finalScore = ReviewScoring.finalScore(new ArrayList<>(items.values()), fields);
        ReviewSupport.touch(r);
        audit.record(r.companyId, AuditService.ACTOR_USER, principal.requireUserId(), "REVIEW", r.id, auditAction,
                before, after);
    }

    /** Rater upload of employee_email, field, value. Only rows for the uploader's own DRAFT reviews are accepted. */
    @Transactional
    @TenantScoped
    public int importCsv(UUID cycleId, byte[] body) {
        UUID cid = principal.requireCompanyId();
        UUID me = principal.requireUserId();
        ReviewCycle c = ReviewCycle.find("id = ?1 and companyId = ?2", cycleId, cid).firstResult();
        if (c == null) throw ApiException.notFound("CYCLE_NOT_FOUND", "No such cycle in this company");
        CycleService.requireOpen(c);
        List<ReviewCsv.Row> rows = ReviewCsv.read(body, CSV_COLUMNS);

        List<Map<String, Object>> errors = new ArrayList<>();
        Map<UUID, List<Map<String, Object>>> changes = new LinkedHashMap<>();
        Map<String, Review> reviewByEmail = new HashMap<>();
        Map<UUID, Map<String, KpiField>> fieldsByName = new HashMap<>();
        Map<UUID, Map<UUID, ReviewItem>> itemsByReview = new HashMap<>();
        for (ReviewCsv.Row row : rows) {
            String email = row.get("employee_email") == null ? null : Emails.normalize(row.get("employee_email"));
            Review r = email == null ? null : reviewByEmail.computeIfAbsent(email, e -> reviewFor(c, e));
            if (r == null || !me.equals(r.raterId)) {
                errors.add(ReviewCsv.error(row.number(), "employee_email", "you don't rate anyone with that email in this cycle"));
                continue;
            }
            if (r.state != ReviewState.DRAFT) {
                errors.add(ReviewCsv.error(row.number(), "employee_email", "this review was already submitted"));
                continue;
            }
            String name = row.get("field") == null ? "" : row.get("field").toLowerCase(Locale.ROOT);
            KpiField f = r.templateId == null ? null : fieldsByName.computeIfAbsent(r.templateId, MarkService::byName).get(name);
            if (f == null) {
                errors.add(ReviewCsv.error(row.number(), "field", "no field with that name on this employee's KPIs"));
                continue;
            }
            String value = row.get("value");
            Map<String, Object> change = new HashMap<>();
            change.put("fieldId", f.id.toString());
            try {
                switch (f.type) {
                    case RATING_1_5 -> {
                        int rating = Integer.parseInt(value == null ? "" : value);
                        if (rating < 1 || rating > 5) throw new IllegalArgumentException("rating must be 1–5");
                        change.put("rating", rating);
                    }
                    case YES_NO -> {
                        Boolean yes = parseYesNo(value);
                        if (yes == null) throw new IllegalArgumentException("value must be yes or no");
                        change.put("yes", yes);
                    }
                    case NUMERIC -> {
                        BigDecimal actual = ReviewSupport.number(value);
                        if (actual == null) throw new IllegalArgumentException("value is required");
                        ReviewItem item = itemsByReview.computeIfAbsent(r.id, k -> TargetService.itemsByField(r)).get(f.id);
                        if (item == null || item.target == null) {
                            throw new IllegalArgumentException("set a target for '" + f.name + "' first");
                        }
                        ReviewItem probe = new ReviewItem();
                        probe.target = item.target;
                        probe.actual = actual;
                        ReviewScoring.scoreOf(f, probe);
                        change.put("actual", actual);
                    }
                }
                changes.computeIfAbsent(r.id, k -> new ArrayList<>()).add(change);
            } catch (NumberFormatException e) {
                errors.add(ReviewCsv.error(row.number(), "value", "rating must be a whole number from 1 to 5"));
            } catch (IllegalArgumentException | ScoringException e) {
                errors.add(ReviewCsv.error(row.number(), "value", e.getMessage()));
            }
        }
        if (!errors.isEmpty()) throw ReviewCsv.invalid(errors);

        int count = 0;
        for (Map.Entry<UUID, List<Map<String, Object>>> e : changes.entrySet()) {
            Review r = ReviewSupport.lockReview(e.getKey(), cid);
            requireEditable(r);
            applyMarks(r, e.getValue(), "MARKS_IMPORTED");
            count += e.getValue().size();
        }
        return count;
    }

    // --- checks and parsing ---

    private void requireRater(Review r) {
        if (!principal.requireUserId().equals(r.raterId)) {
            throw ApiException.forbidden("NOT_YOUR_REVIEW", "Only the rater can enter marks");
        }
    }

    static void requireEditable(Review r) {
        CycleService.requireOpen(ReviewSupport.cycleOf(r));
        if (r.state != ReviewState.DRAFT) {
            throw ApiException.conflict("INVALID_TRANSITION", "Marks can only change before the review is submitted");
        }
    }

    private static Integer wholeRating(KpiField f, Object v) {
        if (v == null) return null;
        if (!(v instanceof Number n) || n.doubleValue() != Math.rint(n.doubleValue())) {
            throw new ApiException(400, "INVALID_NUMBER", "Rating must be a whole number from 1 to 5",
                    List.of(Map.of("fieldId", f.id.toString())));
        }
        if (n.intValue() < 1 || n.intValue() > 5 || n.doubleValue() != n.intValue()) {
            throw new ScoringException("RATING_OUT_OF_RANGE", "Rating must be between 1 and 5", f.id);
        }
        return n.intValue();
    }

    private static Boolean yes(KpiField f, Object v) {
        if (v == null || v instanceof Boolean) return (Boolean) v;
        throw new ApiException(400, "VALIDATION_FAILED", "yes must be true or false", List.of(Map.of("fieldId", f.id.toString())));
    }

    private static String comment(Object v) {
        if (v == null) return null;
        String s = v instanceof String str ? str.trim() : "";
        if (s.length() > MAX_COMMENT) throw ReviewSupport.invalid("comment", "can be at most " + MAX_COMMENT + " characters");
        return s.isEmpty() ? null : s;
    }

    static Boolean parseYesNo(String v) {
        if (v == null) return null;
        return switch (v.trim().toLowerCase(Locale.ROOT)) {
            case "yes", "y", "true", "1" -> true;
            case "no", "n", "false", "0" -> false;
            default -> null;
        };
    }

    private static Map<String, Object> snapshot(ReviewItem i) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("rating", i.rating);
        m.put("yes", i.yesNo);
        m.put("actual", i.actual);
        m.put("score", i.score);
        m.put("comment", i.comment);
        return m;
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

    private static UUID parseUuid(Object v) {
        try {
            return v instanceof String s ? UUID.fromString(s) : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
