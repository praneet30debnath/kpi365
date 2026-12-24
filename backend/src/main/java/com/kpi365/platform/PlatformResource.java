package com.kpi365.platform;

import com.kpi365.platform.PlatformDtos.CompanySummary;
import com.kpi365.platform.PlatformDtos.CreateCompanyRequest;
import com.kpi365.platform.PlatformDtos.CreatedCompany;
import com.kpi365.platform.PlatformDtos.GrantAdminRequest;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import java.util.List;
import java.util.UUID;

@Path("/platform/companies")
@RolesAllowed("platform")
@Produces(MediaType.APPLICATION_JSON)
public class PlatformResource {

    @Inject CompanyService companies;

    @POST
    @Consumes(MediaType.APPLICATION_JSON)
    public Response create(@Valid @NotNull CreateCompanyRequest body) {
        CreatedCompany created = companies.create(body.name(), body.adminName(), body.adminEmail());
        return Response.status(201).entity(created).build();
    }

    @GET
    public List<CompanySummary> list() {
        return companies.list();
    }

    @POST
    @Path("/{id}/suspend")
    public Response suspend(@PathParam("id") UUID id) {
        companies.suspend(id);
        return Response.noContent().build();
    }

    @POST
    @Path("/{id}/reactivate")
    public Response reactivate(@PathParam("id") UUID id) {
        companies.reactivate(id);
        return Response.noContent().build();
    }

    @POST
    @Path("/{id}/admins")
    @Consumes(MediaType.APPLICATION_JSON)
    public Response grantAdmin(@PathParam("id") UUID id, @Valid @NotNull GrantAdminRequest body) {
        companies.grantAdmin(id, body.userId());
        return Response.noContent().build();
    }
}
