package com.kpi365.kpi.scoring;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Achievement thresholds (percent of target) for scores 5, 4, 3 and 2; anything below {@code min2} scores 1.
 */
public record Bands(BigDecimal min5, BigDecimal min4, BigDecimal min3, BigDecimal min2) {

    public static final BigDecimal MAX = new BigDecimal("1000");
    public static final Bands DEFAULT = new Bands(
            new BigDecimal("100"), new BigDecimal("90"), new BigDecimal("75"), new BigDecimal("50"));

    /** Empty when valid: all present, each 0–1000, strictly decreasing. */
    public List<String> problems() {
        List<String> out = new ArrayList<>();
        BigDecimal[] v = {min5, min4, min3, min2};
        for (BigDecimal b : v) {
            if (b == null) {
                out.add("all four band thresholds are required");
                return out;
            }
            if (b.signum() < 0 || b.compareTo(MAX) > 0) out.add("band thresholds must be between 0 and 1000");
            if (b.stripTrailingZeros().scale() > 2) out.add("band thresholds can have at most 2 decimals");
        }
        for (int i = 1; i < v.length; i++) {
            if (v[i].compareTo(v[i - 1]) >= 0) {
                out.add("band thresholds must go down from score 5 to score 2");
                break;
            }
        }
        return out;
    }

    /**
     * Score for achievement = numerator ÷ denominator, compared exactly (numerator × 100 ≥ band × denominator),
     * so nothing just under a band edge is rounded up into it. Denominator must be positive.
     */
    public int scoreForRatio(BigDecimal numerator, BigDecimal denominator) {
        BigDecimal scaled = numerator.multiply(new BigDecimal("100"));
        if (scaled.compareTo(min5.multiply(denominator)) >= 0) return 5;
        if (scaled.compareTo(min4.multiply(denominator)) >= 0) return 4;
        if (scaled.compareTo(min3.multiply(denominator)) >= 0) return 3;
        if (scaled.compareTo(min2.multiply(denominator)) >= 0) return 2;
        return 1;
    }

    public int scoreFor(BigDecimal achievementPercent) {
        if (achievementPercent.compareTo(min5) >= 0) return 5;
        if (achievementPercent.compareTo(min4) >= 0) return 4;
        if (achievementPercent.compareTo(min3) >= 0) return 3;
        if (achievementPercent.compareTo(min2) >= 0) return 2;
        return 1;
    }
}
