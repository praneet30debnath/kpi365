package com.kpi365.review;

import com.kpi365.review.ReviewDtos.ReviewSummary;
import io.quarkus.security.Authenticated;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

import java.util.List;

/** My approvals inbox. */
@Path("/approvals")
@Authenticated
@Produces(MediaType.APPLICATION_JSON)
public class ApprovalResource {

    @Inject ApprovalService approvals;

    @GET
    public List<ReviewSummary> inbox() {
        return approvals.inbox();
    }
}
