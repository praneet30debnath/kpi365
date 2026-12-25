package com.kpi365.kpi.scoring;

import com.kpi365.kpi.Direction;
import com.kpi365.kpi.FieldType;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ScoreCalculatorTest {

    static FieldDef rating(int weight) {
        return new FieldDef(UUID.randomUUID(), FieldType.RATING_1_5, weight, null, null);
    }

    static FieldDef yesNo(int weight) {
        return new FieldDef(UUID.randomUUID(), FieldType.YES_NO, weight, null, null);
    }

    static FieldDef numeric(Direction d, Bands b) {
        return new FieldDef(UUID.randomUUID(), FieldType.NUMERIC, 100, d, b);
    }

    static FieldDef higher() { return numeric(Direction.HIGHER_BETTER, Bands.DEFAULT); }
    static FieldDef lower() { return numeric(Direction.LOWER_BETTER, Bands.DEFAULT); }

    static BigDecimal d(String s) { return new BigDecimal(s); }

    static int score(FieldDef f, String actual, String target) {
        return ScoreCalculator.fieldScore(f, FieldInput.numeric(d(actual), d(target)));
    }

    static String code(Runnable r) {
        return assertThrows(ScoringException.class, r::run).code();
    }

    @Test
    void rating_isTheRating() {
        assertEquals(4, ScoreCalculator.fieldScore(rating(10), FieldInput.rating(4)));
    }

    @Test
    void rating_outOfRange_rejected() {
        assertEquals("RATING_OUT_OF_RANGE", code(() -> ScoreCalculator.fieldScore(rating(10), FieldInput.rating(0))));
        assertEquals("RATING_OUT_OF_RANGE", code(() -> ScoreCalculator.fieldScore(rating(10), FieldInput.rating(6))));
    }

    @Test
    void yesNo_yesFiveNoOne() {
        assertEquals(5, ScoreCalculator.fieldScore(yesNo(10), FieldInput.yesNo(true)));
        assertEquals(1, ScoreCalculator.fieldScore(yesNo(10), FieldInput.yesNo(false)));
    }

    @Test
    void numeric_higherBetter_defaultBands() {
        assertEquals(3, score(higher(), "850000", "1000000"));
        assertEquals(5, score(higher(), "1000000", "1000000"));
        assertEquals(1, score(higher(), "400000", "1000000"));
    }

    @Test
    void numeric_lowerBetter_flipsRatio() {
        assertEquals(3, score(lower(), "12", "10"));
        assertEquals(5, score(lower(), "9", "10"));
    }

    @Test
    void numeric_lowerBetter_actualZero_isFive() {
        assertEquals(5, score(lower(), "0", "5"));
    }

    @Test
    void numeric_exactlyOnThreshold_getsHigherScore() {
        assertEquals(4, score(higher(), "90", "100"));
        assertEquals(3, score(higher(), "89.99", "100"));
        assertEquals(2, score(higher(), "50", "100"));
        assertEquals(1, score(higher(), "49.99", "100"));
    }

    @Test
    void numeric_customBands() {
        Bands b = new Bands(d("120"), d("100"), d("80"), d("60"));
        assertEquals(4, score(numeric(Direction.HIGHER_BETTER, b), "110", "100"));
    }

    @Test
    void numeric_zeroTarget_rejected() {
        assertEquals("TARGET_NOT_POSITIVE", code(() -> score(higher(), "5", "0")));
        assertEquals("TARGET_NOT_POSITIVE", code(() -> score(higher(), "5", "-1")));
    }

    @Test
    void numeric_negativeActual_rejected() {
        assertEquals("ACTUAL_NEGATIVE", code(() -> score(higher(), "-1", "10")));
    }

    @Test
    void missingInput_rejected() {
        assertEquals("INPUT_MISSING",
                code(() -> ScoreCalculator.fieldScore(higher(), FieldInput.numeric(null, d("10")))));
        assertEquals("INPUT_MISSING",
                code(() -> ScoreCalculator.fieldScore(rating(10), FieldInput.yesNo(true))));
        assertEquals("INPUT_MISSING", code(() -> ScoreCalculator.fieldScore(yesNo(10), null)));
    }

    @Test
    void finalScore_isWeightedAverage() {
        Map<FieldDef, Integer> scores = new LinkedHashMap<>();
        scores.put(rating(50), 5);
        scores.put(rating(30), 3);
        scores.put(rating(20), 1);
        assertEquals(d("3.60"), ScoreCalculator.finalScore(scores));
    }

    @Test
    void finalScore_fromWeightedPairs() {
        assertEquals(d("3.60"), ScoreCalculator.finalScore(java.util.List.of(
                new ScoreCalculator.WeightedScore(50, 5),
                new ScoreCalculator.WeightedScore(30, 3),
                new ScoreCalculator.WeightedScore(20, 1))));
    }

    @Test
    void finalScore_allFives_isFive() {
        Map<FieldDef, Integer> scores = new LinkedHashMap<>();
        scores.put(rating(60), 5);
        scores.put(rating(40), 5);
        assertEquals(d("5.00"), ScoreCalculator.finalScore(scores));
    }

    @Test
    void bands_notDecreasing_reportsProblem() {
        assertFalse(new Bands(d("100"), d("100"), d("75"), d("50")).problems().isEmpty());
        assertTrue(Bands.DEFAULT.problems().isEmpty());
        assertFalse(new Bands(d("100"), null, d("75"), d("50")).problems().isEmpty());
        assertFalse(new Bands(d("1001"), d("90"), d("75"), d("50")).problems().isEmpty());
    }

    // Final review I3: numeric(8,2) would silently round finer bands and could break the decreasing order
    @Test
    void bands_moreThanTwoDecimals_reportsProblem() {
        assertFalse(new Bands(d("90.004"), d("90.001"), d("75"), d("50")).problems().isEmpty());
        assertTrue(new Bands(d("92.5"), d("90.25"), d("75"), d("50")).problems().isEmpty());
    }

    // Final review I4: no rounding before the band comparison; 89.99996% is below 90%
    @Test
    void numeric_justUnderThreshold_isNotRoundedUp() {
        assertEquals(3, score(higher(), "899999.6", "1000000"));
        assertEquals(4, score(higher(), "900000", "1000000"));
    }

    // Final review I5: "zero complaints" is a natural lower-is-better target
    @Test
    void numeric_lowerBetter_zeroTarget() {
        assertEquals(5, score(lower(), "0", "0"));
        assertEquals(1, score(lower(), "1", "0"));
        assertEquals("TARGET_NOT_POSITIVE", code(() -> score(lower(), "1", "-1")));
    }
}
