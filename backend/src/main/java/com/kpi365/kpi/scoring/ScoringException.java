package com.kpi365.kpi.scoring;

import java.util.UUID;

/** A mark that cannot be scored (missing, out of range, impossible target). Rendered as 400. */
public class ScoringException extends RuntimeException {

    private final String code;
    private final UUID fieldId;

    public ScoringException(String code, String message) {
        this(code, message, null);
    }

    public ScoringException(String code, String message, UUID fieldId) {
        super(message);
        this.code = code;
        this.fieldId = fieldId;
    }

    public String code() { return code; }
    public UUID fieldId() { return fieldId; }

    ScoringException forField(UUID id) {
        return new ScoringException(code, getMessage(), id);
    }
}
