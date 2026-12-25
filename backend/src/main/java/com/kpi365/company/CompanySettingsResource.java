package com.kpi365.company;

import com.kpi365.company.CompanySettingsService.SettingsView;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;

import java.util.Map;

@Path("/company/settings")
@RolesAllowed("admin")
@Produces(MediaType.APPLICATION_JSON)
public class CompanySettingsResource {

    @Inject CompanySettingsService settings;

    @GET
    public SettingsView get() {
        return settings.get();
    }

    @PATCH
    @Consumes(MediaType.APPLICATION_JSON)
    public SettingsView update(Map<String, Object> body) {
        return settings.update(body);
    }
}
