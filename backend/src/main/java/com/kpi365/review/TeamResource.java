package com.kpi365.review;

import com.kpi365.review.ReviewDtos.ReviewSummary;
import io.quarkus.security.Authenticated;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;

import java.util.List;
import java.util.UUID;

/** A manager's whole subtree, read-only. */
@Path("/team")
@Authenticated
@Produces(MediaType.APPLICATION_JSON)
public class TeamResource {

    @Inject ReviewReader reader;

    @GET
    public List<ReviewSummary> team(@QueryParam("cycleId") UUID cycleId) {
        return reader.team(cycleId);
    }
}
