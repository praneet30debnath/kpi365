package com.kpi365.kpi.scoring;

import com.kpi365.kpi.Direction;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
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
                    yield numericScore(f, in.actual(), in.target());
                }
            };
        } catch (ScoringException e) {
            throw e.fieldId() == null && f.id() != null ? e.forField(f.id()) : e;
        }
    }

    /**
     * Band score compared exactly, without rounding. Lower-is-better: an actual of 0 always scores 5; a target of 0
     * (e.g. "zero complaints") scores 5 for an actual of 0 and 1 for anything above it.
     */
    static int numericScore(FieldDef f, BigDecimal actual, BigDecimal target) {
        validate(f, actual, target);
        if (f.direction() == Direction.LOWER_BETTER) {
            if (actual.signum() == 0) return 5;
            if (target.signum() == 0) return 1;
            return f.bands().scoreForRatio(target, actual);
        }
        return f.bands().scoreForRatio(actual, target);
    }

    /**
     * Percent of target achieved, for display (4 decimals, rounded down). For lower-is-better the ratio is flipped;
     * an actual of 0 shows as the maximum.
     */
    public static BigDecimal achievementPercent(FieldDef f, BigDecimal actual, BigDecimal target) {
        validate(f, actual, target);
        if (f.direction() == Direction.LOWER_BETTER) {
            if (actual.signum() == 0) return Bands.MAX;
            if (target.signum() == 0) return BigDecimal.ZERO;
            return target.multiply(HUNDRED).divide(actual, 4, RoundingMode.DOWN);
        }
        return actual.multiply(HUNDRED).divide(target, 4, RoundingMode.DOWN);
    }

    private static void validate(FieldDef f, BigDecimal actual, BigDecimal target) {
        boolean zeroTargetAllowed = f.direction() == Direction.LOWER_BETTER;
        if (target.signum() < 0 || (target.signum() == 0 && !zeroTargetAllowed)) {
            throw new ScoringException("TARGET_NOT_POSITIVE", "Target must be greater than 0");
        }
        if (actual.signum() < 0) {
            throw new ScoringException("ACTUAL_NEGATIVE", "Actual value cannot be negative");
        }
    }

    public record WeightedScore(int weight, int score) {}

    /** Σ(score × weight) ÷ 100, two decimals. */
    public static BigDecimal finalScore(List<WeightedScore> scores) {
        long sum = 0;
        for (WeightedScore s : scores) sum += (long) s.score() * s.weight();
        return BigDecimal.valueOf(sum).divide(HUNDRED, 2, RoundingMode.HALF_UP);
    }

    public static BigDecimal finalScore(Map<FieldDef, Integer> fieldScores) {
        return finalScore(fieldScores.entrySet().stream()
                .map(e -> new WeightedScore(e.getKey().weight(), e.getValue())).toList());
    }

    private static ScoringException missing() {
        return new ScoringException("INPUT_MISSING", "A mark is required for this field");
    }
}
