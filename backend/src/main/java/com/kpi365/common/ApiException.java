package com.kpi365.common;

import java.util.List;

/** An error with an HTTP status and a stable machine-readable code, rendered as {code, message, details}. */
public class ApiException extends RuntimeException {

    private final int status;
    private final String code;
    private final List<Object> details;

    public ApiException(int status, String code, String message) {
        this(status, code, message, null);
    }

    public ApiException(int status, String code, String message, List<Object> details) {
        super(message);
        this.status = status;
        this.code = code;
        this.details = details;
    }

    public int status() { return status; }
    public String code() { return code; }
    public List<Object> details() { return details; }

    public static ApiException notFound(String code, String message) { return new ApiException(404, code, message); }
    public static ApiException badRequest(String code, String message) { return new ApiException(400, code, message); }
    public static ApiException conflict(String code, String message) { return new ApiException(409, code, message); }
    public static ApiException forbidden(String code, String message) { return new ApiException(403, code, message); }
}
