package com.kpi365.common;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.persistence.OptimisticLockException;
import jakarta.persistence.PersistenceException;
import jakarta.validation.ConstraintViolationException;
import org.jboss.logging.Logger;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.jboss.resteasy.reactive.server.ServerExceptionMapper;

import java.util.List;
import java.util.Map;

/** Renders every error as {"code", "message", "details"?}. */
public class ApiExceptionMapper {

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ErrorBody(String code, String message, List<Object> details) {}

    @ServerExceptionMapper
    public Response api(ApiException e) {
        return json(e.status(), new ErrorBody(e.code(), e.getMessage(), e.details()));
    }

    static final String EMAIL_UNIQUE_INDEX = "app_user_email_uq";
    private static final Logger LOG = Logger.getLogger(ApiExceptionMapper.class);

    /** Lost an optimistic-lock race at flush (two edits of the same row at once). */
    @ServerExceptionMapper
    public Response optimisticLock(OptimisticLockException e) {
        return json(409, new ErrorBody("STALE_VERSION", "Someone else changed this record; reload and try again", null));
    }

    /**
     * Database errors. The email pre-check can lose a race with a concurrent insert; the unique index then
     * decides, and that must read as 409 EMAIL_IN_USE rather than a 500.
     */
    @ServerExceptionMapper
    public Response persistence(PersistenceException e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof OptimisticLockException ole) return optimisticLock(ole);
            if (t instanceof org.hibernate.exception.ConstraintViolationException cve
                    && EMAIL_UNIQUE_INDEX.equals(cve.getConstraintName())) {
                return json(409, new ErrorBody("EMAIL_IN_USE", "That email address is already in use", null));
            }
            if (t instanceof org.hibernate.exception.ConstraintViolationException cve
                    && "kpi_template_published_key_uq".equals(cve.getConstraintName())) {
                return json(409, new ErrorBody("TEMPLATE_KEY_CONFLICT",
                        "Another template is already published for this role and department", null));
            }
            if (t instanceof org.hibernate.exception.ConstraintViolationException cve
                    && ("kpi_template_one_draft_uq".equals(cve.getConstraintName())
                    || "kpi_template_family_version_uq".equals(cve.getConstraintName()))) {
                return json(409, new ErrorBody("DRAFT_EXISTS", "This template already has a draft version", null));
            }
            if (t instanceof org.hibernate.exception.ConstraintViolationException cve
                    && "review_cycle_one_open_uq".equals(cve.getConstraintName())) {
                return json(409, new ErrorBody("CYCLE_ALREADY_OPEN", "Another cycle is already open; close it first", null));
            }
            if (t instanceof org.hibernate.exception.ConstraintViolationException cve
                    && "review_cycle_employee_uq".equals(cve.getConstraintName())) {
                return json(409, new ErrorBody("REVIEW_EXISTS", "This employee already has a review in this cycle", null));
            }
        }
        LOG.error("Unhandled persistence error", e);
        return json(500, new ErrorBody("INTERNAL_ERROR", "Something went wrong", null));
    }

    /** A mark that can't be scored (missing, out of range, impossible target), pointing at the field when known. */
    @ServerExceptionMapper
    public Response scoring(com.kpi365.kpi.scoring.ScoringException e) {
        List<Object> details = e.fieldId() == null ? null : List.of(Map.of("fieldId", e.fieldId().toString()));
        return json(400, new ErrorBody(e.code(), e.getMessage(), details));
    }

    @ServerExceptionMapper
    public Response validation(ConstraintViolationException e) {
        List<Object> details = e.getConstraintViolations().stream()
                .<Object>map(v -> Map.of("field", lastNode(v.getPropertyPath().toString()), "message", v.getMessage()))
                .toList();
        return json(400, new ErrorBody("VALIDATION_FAILED", "Request is invalid", details));
    }

    private static String lastNode(String path) {
        int dot = path.lastIndexOf('.');
        return dot < 0 ? path : path.substring(dot + 1);
    }

    private static Response json(int status, ErrorBody body) {
        return Response.status(status).type(MediaType.APPLICATION_JSON).entity(body).build();
    }
}
