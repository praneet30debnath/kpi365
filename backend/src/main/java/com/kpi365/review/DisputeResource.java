package com.kpi365.review;

import com.kpi365.review.ReviewDtos.DisputeRow;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

import java.util.List;

/** The Admin's disputes queue. */
@Path("/disputes")
@RolesAllowed("admin")
@Produces(MediaType.APPLICATION_JSON)
public class DisputeResource {

    @Inject OutcomeService outcomes;

    @GET
    public List<DisputeRow> open() {
        return outcomes.openDisputes();
    }
}
