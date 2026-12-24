package com.kpi365.kpi.scoring;

import com.kpi365.kpi.Direction;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;

/**
 * Turns marks into scores (spec §5.1). Every field scores 1–5; the final score is the weighted average.
 * Pure and stateless: no database, so review cycles can call it directly.
 */
public final class ScoreCalculator {

    private static final BigDecimal HUNDRED = new BigDecimal("100");

    private ScoreCalculator() {}

    public static int fieldScore(FieldDef f, FieldInput in) {
        try {
            return switch (f.type()) {
                case RATING_1_5 -> {
                    if (in == null || in.rating() == null) throw missing();
                    if (in.rating() < 1 || in.rating() > 5) {
                        throw new ScoringException("RATING_OUT_OF_RANGE", "Rating must be between 1 and 5");
                    }
                    yield in.rating();
                }
                case YES_NO -> {
                    if (in == null || in.yes() == null) throw missing();
                    yield in.yes() ? 5 : 1;
                }
                case NUMERIC -> {
                    if (in == null || in.actual() == null || in.target() == null) throw missing();
                    yield f.bands().scoreFor(achievementPercent(f, in.actual(), in.target()));
                }
            };
        } catch (ScoringException e) {
            throw e.fieldId() == null && f.id() != null ? e.forField(f.id()) : e;
        }
    }

    /** Percent of target achieved; for lower-is-better the ratio is flipped, and an actual of 0 is the maximum. */
    public static BigDecimal achievementPercent(FieldDef f, BigDecimal actual, BigDecimal target) {
        if (target.signum() <= 0) {
            throw new ScoringException("TARGET_NOT_POSITIVE", "Target must be greater than 0");
        }
        if (actual.signum() < 0) {
            throw new ScoringException("ACTUAL_NEGATIVE", "Actual value cannot be negative");
        }
        if (f.direction() == Direction.LOWER_BETTER) {
            if (actual.signum() == 0) return Bands.MAX;
            return target.multiply(HUNDRED).divide(actual, 4, RoundingMode.HALF_UP);
        }
        return actual.multiply(HUNDRED).divide(target, 4, RoundingMode.HALF_UP);
    }

    /** Σ(score × weight) ÷ 100, two decimals. */
    public static BigDecimal finalScore(Map<FieldDef, Integer> fieldScores) {
        BigDecimal sum = BigDecimal.ZERO;
        for (Map.Entry<FieldDef, Integer> e : fieldScores.entrySet()) {
            sum = sum.add(BigDecimal.valueOf((long) e.getValue() * e.getKey().weight()));
        }
        return sum.divide(HUNDRED, 2, RoundingMode.HALF_UP);
    }

    private static ScoringException missing() {
        return new ScoringException("INPUT_MISSING", "A mark is required for this field");
    }
}
