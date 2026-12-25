package com.kpi365.review;

import com.kpi365.kpi.KpiField;
import com.kpi365.kpi.scoring.FieldInput;
import com.kpi365.kpi.scoring.ScoreCalculator;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Applies the Plan 2 scoring engine to review items. */
final class ReviewScoring {

    private ReviewScoring() {}

    /** The 1–5 score once the mark is complete, else null. Invalid marks throw {@code ScoringException}. */
    static Integer scoreOf(KpiField f, ReviewItem i) {
        return switch (f.type) {
            case RATING_1_5 -> i.rating == null ? null : ScoreCalculator.fieldScore(f.toDef(), FieldInput.rating(i.rating));
            case YES_NO -> i.yesNo == null ? null : ScoreCalculator.fieldScore(f.toDef(), FieldInput.yesNo(i.yesNo));
            case NUMERIC -> i.actual == null || i.target == null ? null
                    : ScoreCalculator.fieldScore(f.toDef(), FieldInput.numeric(i.actual, i.target));
        };
    }

    /** Σ(score × weight) ÷ 100 over the review's items; null while any item is unscored. */
    static BigDecimal finalScore(List<ReviewItem> items, Map<UUID, KpiField> fields) {
        if (items.isEmpty() || items.stream().anyMatch(i -> i.score == null)) return null;
        return ScoreCalculator.finalScore(items.stream()
                .map(i -> new ScoreCalculator.WeightedScore(fields.get(i.fieldId).weight, i.score)).toList());
    }
}
