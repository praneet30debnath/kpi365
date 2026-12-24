package com.kpi365.auth;

import com.kpi365.auth.AuthDtos.UserView;
import com.kpi365.security.CurrentPrincipal;
import io.quarkus.security.Authenticated;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

@Path("/me")
@Authenticated
@Produces(MediaType.APPLICATION_JSON)
public class MeResource {

    @Inject AuthService auth;
    @Inject CurrentPrincipal principal;

    @GET
    public UserView me() {
        return principal.isPlatform() ? auth.mePlatform() : auth.me();
    }
}
