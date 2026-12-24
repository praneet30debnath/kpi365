package com.kpi365.kpi;

import com.kpi365.kpi.TemplateDtos.CreateTemplateRequest;
import com.kpi365.kpi.TemplateDtos.TemplateView;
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

@Path("/templates")
@RolesAllowed("admin")
@Produces(MediaType.APPLICATION_JSON)
public class TemplateResource {

    @Inject TemplateService templates;

    @POST
    @Consumes(MediaType.APPLICATION_JSON)
    public Response create(@Valid @NotNull CreateTemplateRequest body) {
        return Response.status(201).entity(templates.create(body)).build();
    }

    @GET
    public List<TemplateView> list(@QueryParam("status") TemplateStatus status) {
        return templates.list(status);
    }

    @GET
    @Path("/coverage")
    public List<TemplateDtos.CoverageRow> coverage() {
        return templates.coverage();
    }

    @GET
    @Path("/{id}")
    public TemplateView get(@PathParam("id") UUID id) {
        return templates.get(id);
    }

    @PATCH
    @Path("/{id}")
    @Consumes(MediaType.APPLICATION_JSON)
    public TemplateView update(@PathParam("id") UUID id, Map<String, Object> body) {
        return templates.update(id, body);
    }

    @PUT
    @Path("/{id}/fields")
    @Consumes(MediaType.APPLICATION_JSON)
    public TemplateView replaceFields(@PathParam("id") UUID id, Map<String, Object> body) {
        return templates.replaceFields(id, body);
    }

    @POST
    @Path("/{id}/publish")
    @Consumes(MediaType.APPLICATION_JSON)
    public TemplateView publish(@PathParam("id") UUID id, Map<String, Object> body) {
        return templates.publish(id, body);
    }

    @POST
    @Path("/{id}/new-version")
    public Response newVersion(@PathParam("id") UUID id) {
        return Response.status(201).entity(templates.newVersion(id)).build();
    }

    @POST
    @Path("/{id}/archive")
    public Response archive(@PathParam("id") UUID id) {
        templates.archive(id);
        return Response.noContent().build();
    }

    @POST
    @Path("/{id}/preview-score")
    @Consumes(MediaType.APPLICATION_JSON)
    public TemplateDtos.PreviewResult previewScore(@PathParam("id") UUID id, Map<String, Object> body) {
        return templates.previewScore(id, body);
    }

    @DELETE
    @Path("/{id}")
    public Response delete(@PathParam("id") UUID id) {
        templates.delete(id);
        return Response.noContent().build();
    }
}
