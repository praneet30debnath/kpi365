package com.kpi365.review;

import com.kpi365.review.ReviewDtos.ReviewSummary;
import com.kpi365.review.ReviewDtos.ReviewView;
import io.quarkus.security.Authenticated;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Reviews as seen by the signed-in user; what each caller may see or do is decided by the services. */
@Path("/reviews")
@Authenticated
@Produces(MediaType.APPLICATION_JSON)
public class ReviewResource {

    @Inject ReviewReader reader;
    @Inject CycleService cycles;
    @Inject TargetService targets;
    @Inject MarkService marks;
    @Inject ApprovalService approvals;

    @GET
    @Path("/mine")
    public List<ReviewSummary> mine() {
        return reader.mine();
    }

    @GET
    @Path("/{id}")
    public ReviewView get(@PathParam("id") UUID id) {
        return reader.get(id);
    }

    // --- admin fix-ups ---

    @PUT
    @Path("/{id}/rater")
    @RolesAllowed("admin")
    @Consumes(MediaType.APPLICATION_JSON)
    public ReviewView assignRater(@PathParam("id") UUID id, Map<String, Object> body) {
        return cycles.assignRater(id, body);
    }

    @PUT
    @Path("/{id}/template")
    @RolesAllowed("admin")
    @Consumes(MediaType.APPLICATION_JSON)
    public ReviewView assignTemplate(@PathParam("id") UUID id, Map<String, Object> body) {
        return cycles.assignTemplate(id, body);
    }

    @POST
    @Path("/{id}/exclude")
    @RolesAllowed("admin")
    @Consumes(MediaType.APPLICATION_JSON)
    public ReviewView exclude(@PathParam("id") UUID id, Map<String, Object> body) {
        return cycles.exclude(id, body);
    }

    // --- targets ---

    @PUT
    @Path("/{id}/targets")
    @Consumes(MediaType.APPLICATION_JSON)
    public ReviewView setTargets(@PathParam("id") UUID id, Map<String, Object> body) {
        return targets.setTargets(id, body);
    }

    @POST
    @Path("/{id}/acknowledge-targets")
    public ReviewView acknowledgeTargets(@PathParam("id") UUID id) {
        return targets.acknowledge(id);
    }

    // --- rating and approval ---

    @PUT
    @Path("/{id}/marks")
    @Consumes(MediaType.APPLICATION_JSON)
    public ReviewView saveMarks(@PathParam("id") UUID id, Map<String, Object> body) {
        return marks.save(id, body);
    }

    @POST
    @Path("/{id}/submit")
    @Consumes(MediaType.APPLICATION_JSON)
    public ReviewView submit(@PathParam("id") UUID id, Map<String, Object> body) {
        return approvals.submit(id, body);
    }

    @POST
    @Path("/{id}/approve")
    @Consumes(MediaType.APPLICATION_JSON)
    public ReviewView approve(@PathParam("id") UUID id, Map<String, Object> body) {
        return approvals.approve(id, body);
    }

    @POST
    @Path("/{id}/send-back")
    @Consumes(MediaType.APPLICATION_JSON)
    public ReviewView sendBack(@PathParam("id") UUID id, Map<String, Object> body) {
        return approvals.sendBack(id, body);
    }
}
