package com.kpi365.kpi.scoring;

import java.math.BigDecimal;

/** One mark: a 1–5 rating, a yes/no, or an actual value against a target. */
public record FieldInput(Integer rating, Boolean yes, BigDecimal actual, BigDecimal target) {

    public static FieldInput rating(int rating) {
        return new FieldInput(rating, null, null, null);
    }

    public static FieldInput yesNo(boolean yes) {
        return new FieldInput(null, yes, null, null);
    }

    public static FieldInput numeric(BigDecimal actual, BigDecimal target) {
        return new FieldInput(null, null, actual, target);
    }
}
