package com.kpi365.common;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.ConstraintViolationException;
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
