package com.kpi365.users;

import com.kpi365.users.UserDtos.CreateUserRequest;
import com.kpi365.users.UserDtos.UserView;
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

@Path("/users")
@RolesAllowed("admin")
@Produces(MediaType.APPLICATION_JSON)
public class UserResource {

    @Inject UserService users;
    @Inject UserCsvImporter importer;

    public record ImportResult(int created) {}

    @POST
    @Path("/import")
    @Consumes({"text/csv", "application/csv", "application/vnd.ms-excel", MediaType.TEXT_PLAIN,
            MediaType.APPLICATION_OCTET_STREAM})
    public ImportResult importCsv(byte[] body) {
        return new ImportResult(importer.importCsv(body));
    }

    @GET
    public List<UserView> list(@QueryParam("status") UserStatus status) {
        return users.list(status);
    }

    @GET
    @Path("/{id}")
    public UserView get(@PathParam("id") UUID id) {
        return users.get(id);
    }

    @POST
    @Consumes(MediaType.APPLICATION_JSON)
    public Response create(@Valid @NotNull CreateUserRequest body) {
        return Response.status(201).entity(users.create(body)).build();
    }

    @PATCH
    @Path("/{id}")
    @Consumes(MediaType.APPLICATION_JSON)
    public UserView update(@PathParam("id") UUID id, Map<String, Object> body) {
        return users.update(id, body);
    }

    @POST
    @Path("/{id}/deactivate")
    public Response deactivate(@PathParam("id") UUID id) {
        users.deactivate(id);
        return Response.noContent().build();
    }

    @POST
    @Path("/{id}/resend-invite")
    public Response resendInvite(@PathParam("id") UUID id) {
        users.resendInvite(id);
        return Response.noContent().build();
    }
}
