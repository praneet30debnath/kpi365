package com.kpi365.review;

import com.kpi365.common.ApiException;
import jakarta.persistence.LockModeType;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Small helpers shared by the review services. */
final class ReviewSupport {

    private ReviewSupport() {}

    /** All workflow dates compare against the UTC calendar date. */
    static LocalDate today() {
        return LocalDate.now(ZoneOffset.UTC);
    }

    static void checkRowVersion(int current, Map<String, Object> body) {
        if (body == null || !(body.get("rowVersion") instanceof Number v)) throw invalid("rowVersion", "is required");
        if (current != v.intValue()) {
            throw ApiException.conflict("STALE_VERSION", "Someone else changed this record; reload and try again");
        }
    }

    static ApiException invalid(String field, String message) {
        return new ApiException(400, "VALIDATION_FAILED", field + " " + message,
                List.of(Map.of("field", field, "message", message)));
    }

    /** Trimmed text, or an error when missing, blank or longer than {@code max}. */
    static String requiredText(Map<String, Object> body, String key, int max) {
        String s = body == null || !(body.get(key) instanceof String v) ? "" : v.trim();
        if (s.isEmpty() || s.length() > max) throw invalid(key, "must be 1–" + max + " characters");
        return s;
    }

    /** Loads and row-locks a review of the company; nothing about it can change until this transaction ends. */
    static Review lockReview(UUID id, UUID companyId) {
        Review r = Review.<Review>find("id = ?1 and companyId = ?2", id, companyId)
                .withLock(LockModeType.PESSIMISTIC_WRITE).firstResult();
        if (r == null) throw ReviewReader.notFound();
        return r;
    }

    static ReviewCycle cycleOf(Review r) {
        return ReviewCycle.findById(r.cycleId);
    }

    static final BigDecimal MAX_NUMBER = new BigDecimal("1000000000000");

    /**
     * A target or actual from JSON or CSV: 0 to 10^12 with at most 4 decimals. Null stays null.
     *
     * @throws IllegalArgumentException with a readable message when the value is not acceptable
     */
    static BigDecimal number(Object v) {
        if (v == null) return null;
        BigDecimal n;
        try {
            n = v instanceof BigDecimal b ? b : new BigDecimal(v.toString().trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("must be a number");
        }
        if (v instanceof String && v.toString().isBlank()) throw new IllegalArgumentException("must be a number");
        if (n.signum() < 0) throw new IllegalArgumentException("cannot be negative");
        if (n.compareTo(MAX_NUMBER) > 0) throw new IllegalArgumentException("is too large");
        if (n.stripTrailingZeros().scale() > 4) throw new IllegalArgumentException("can have at most 4 decimals");
        return n.stripTrailingZeros().scale() < 0 ? n.setScale(0) : n.stripTrailingZeros();
    }

    /**
     * Moves the review's version now, for changes that only touch its items or steps, so a client holding the old
     * rowVersion gets STALE_VERSION.
     */
    static void touch(Review r) {
        Review.getEntityManager().lock(r, LockModeType.PESSIMISTIC_FORCE_INCREMENT);
    }
}
