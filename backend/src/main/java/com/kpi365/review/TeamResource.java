package com.kpi365.review;

import com.kpi365.review.ReviewDtos.ReviewSummary;
import io.quarkus.security.Authenticated;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import java.util.List;
import java.util.UUID;

/** A manager's whole subtree, read-only. */
@Path("/team")
@Authenticated
@Produces(MediaType.APPLICATION_JSON)
public class TeamResource {

    @Inject ReviewReader reader;
    @Inject ReportService reports;

    @GET
    public List<ReviewSummary> team(@QueryParam("cycleId") UUID cycleId) {
        return reader.team(cycleId);
    }

    @GET
    @Path("/export.csv")
    @Produces("text/csv")
    public Response export(@QueryParam("cycleId") UUID cycleId) {
        return Response.ok(reports.teamCsv(cycleId))
                .header("Content-Disposition", "attachment; filename=\"team-export.csv\"").build();
    }
}
