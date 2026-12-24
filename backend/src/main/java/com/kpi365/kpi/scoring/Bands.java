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
        }
        for (int i = 1; i < v.length; i++) {
            if (v[i].compareTo(v[i - 1]) >= 0) {
                out.add("band thresholds must go down from score 5 to score 2");
                break;
            }
        }
        return out;
    }

    public int scoreFor(BigDecimal achievementPercent) {
        if (achievementPercent.compareTo(min5) >= 0) return 5;
        if (achievementPercent.compareTo(min4) >= 0) return 4;
        if (achievementPercent.compareTo(min3) >= 0) return 3;
        if (achievementPercent.compareTo(min2) >= 0) return 2;
        return 1;
    }
}
