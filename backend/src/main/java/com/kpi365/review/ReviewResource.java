package com.kpi365.review;

import com.kpi365.review.ReviewDtos.ReviewSummary;
import com.kpi365.review.ReviewDtos.ReviewView;
import io.quarkus.security.Authenticated;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;

import java.util.List;
import java.util.UUID;

/** Reviews as seen by the signed-in user; what each caller may see or do is decided by the services. */
@Path("/reviews")
@Authenticated
@Produces(MediaType.APPLICATION_JSON)
public class ReviewResource {

    @Inject ReviewReader reader;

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
}
