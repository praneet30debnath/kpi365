package com.kpi365.review;

import com.kpi365.review.ReviewDtos.CreateCycleRequest;
import com.kpi365.review.ReviewDtos.CycleOverview;
import com.kpi365.review.ReviewDtos.CycleView;
import io.quarkus.security.Authenticated;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@Path("/cycles")
@RolesAllowed("admin")
@Produces(MediaType.APPLICATION_JSON)
public class CycleResource {

    @Inject CycleService cycles;
    @Inject ReviewReader reader;
    @Inject TargetService targets;
    @Inject MarkService marks;
    @Inject ReportService reports;

    public record ImportResult(int updated) {}

    @POST
    @Consumes(MediaType.APPLICATION_JSON)
    public Response create(@Valid @NotNull CreateCycleRequest body) {
        return Response.status(201).entity(cycles.create(body)).build();
    }

    @GET
    public List<CycleView> list() {
        return cycles.list();
    }

    @GET
    @Path("/{id}")
    public CycleView get(@PathParam("id") UUID id) {
        return cycles.get(id);
    }

    @PATCH
    @Path("/{id}")
    @Consumes(MediaType.APPLICATION_JSON)
    public CycleView update(@PathParam("id") UUID id, Map<String, Object> body) {
        return cycles.update(id, body);
    }

    @DELETE
    @Path("/{id}")
    public Response delete(@PathParam("id") UUID id) {
        cycles.delete(id);
        return Response.noContent().build();
    }

    @POST
    @Path("/{id}/open")
    @Consumes(MediaType.APPLICATION_JSON)
    public CycleView open(@PathParam("id") UUID id, Map<String, Object> body) {
        return cycles.open(id, body);
    }

    @POST
    @Path("/{id}/close")
    @Consumes(MediaType.APPLICATION_JSON)
    public CycleView close(@PathParam("id") UUID id, Map<String, Object> body) {
        return cycles.close(id, body);
    }

    @GET
    @Path("/{id}/overview")
    public CycleOverview overview(@PathParam("id") UUID id) {
        return cycles.overview(id);
    }

    @GET
    @Path("/{id}/reviews")
    public List<ReviewDtos.ReviewSummary> reviews(@PathParam("id") UUID id, @QueryParam("state") ReviewState state,
                                                  @QueryParam("needsRater") Boolean needsRater,
                                                  @QueryParam("needsTemplate") Boolean needsTemplate) {
        return reader.adminList(id, state, needsRater, needsTemplate);
    }

    @POST
    @Path("/{id}/reviews")
    @Consumes(MediaType.APPLICATION_JSON)
    public Response addReview(@PathParam("id") UUID id, Map<String, Object> body) {
        return Response.status(201).entity(cycles.addReview(id, body)).build();
    }

    @POST
    @Path("/{id}/targets/import")
    @Consumes({"text/csv", "application/csv", "application/vnd.ms-excel", MediaType.TEXT_PLAIN,
            MediaType.APPLICATION_OCTET_STREAM})
    public ImportResult importTargets(@PathParam("id") UUID id, @QueryParam("reason") String reason, byte[] body) {
        return new ImportResult(targets.importCsv(id, body, reason));
    }

    /** Any rater, not only Admins: rows are accepted only for reviews the uploader rates. */
    @POST
    @Path("/{id}/actuals/import")
    @Authenticated
    @Consumes({"text/csv", "application/csv", "application/vnd.ms-excel", MediaType.TEXT_PLAIN,
            MediaType.APPLICATION_OCTET_STREAM})
    public ImportResult importActuals(@PathParam("id") UUID id, byte[] body) {
        return new ImportResult(marks.importCsv(id, body));
    }

    @GET
    @Path("/{id}/report")
    public List<ReportService.ReportRow> report(@PathParam("id") UUID id) {
        return reports.report(id);
    }

    @GET
    @Path("/{id}/report.csv")
    @Produces("text/csv")
    public Response reportCsv(@PathParam("id") UUID id) {
        return Response.ok(reports.reportCsv(id))
                .header("Content-Disposition", "attachment; filename=\"cycle-report.csv\"").build();
    }
}
