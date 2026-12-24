package com.kpi365.auth;

import com.kpi365.auth.AuthDtos.EmailRequest;
import com.kpi365.auth.AuthDtos.LoginRequest;
import com.kpi365.auth.AuthDtos.TokenPasswordRequest;
import com.kpi365.auth.AuthDtos.Session;
import jakarta.annotation.security.PermitAll;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.NewCookie;
import jakarta.ws.rs.core.Response;

@Path("/auth")
@PermitAll
@Produces(MediaType.APPLICATION_JSON)
public class AuthResource {

    public static final String REFRESH_COOKIE = "kpi365_refresh";
    static final String COOKIE_PATH = "/api/auth";
    static final int REFRESH_MAX_AGE = (int) TokenService.REFRESH_TTL.toSeconds();

    @Inject AuthService auth;

    @POST
    @Path("/login")
    @Consumes(MediaType.APPLICATION_JSON)
    public Response login(LoginRequest body) {
        Session s = auth.login(body == null ? null : body.email(), body == null ? null : body.password());
        return withSession(s);
    }

    @POST
    @Path("/refresh")
    public Response refresh(@CookieParam(REFRESH_COOKIE) String refreshToken) {
        return withSession(auth.refresh(refreshToken));
    }

    @POST
    @Path("/logout")
    public Response logout(@CookieParam(REFRESH_COOKIE) String refreshToken) {
        auth.logout(refreshToken);
        return Response.noContent().cookie(cookie("", 0)).build();
    }

    @POST
    @Path("/accept-invite")
    @Consumes(MediaType.APPLICATION_JSON)
    public Response acceptInvite(TokenPasswordRequest body) {
        return withSession(auth.acceptInvite(body == null ? null : body.token(), body == null ? null : body.password()));
    }

    @POST
    @Path("/forgot-password")
    @Consumes(MediaType.APPLICATION_JSON)
    public Response forgotPassword(EmailRequest body) {
        auth.forgotPassword(body == null ? null : body.email());
        return Response.noContent().build();
    }

    @POST
    @Path("/reset-password")
    @Consumes(MediaType.APPLICATION_JSON)
    public Response resetPassword(TokenPasswordRequest body) {
        auth.resetPassword(body == null ? null : body.token(), body == null ? null : body.password());
        return Response.noContent().build();
    }

    static Response withSession(Session s) {
        return Response.ok(s.view()).cookie(cookie(s.refreshToken(), REFRESH_MAX_AGE)).build();
    }

    static NewCookie cookie(String value, int maxAge) {
        return new NewCookie.Builder(REFRESH_COOKIE)
                .value(value)
                .path(COOKIE_PATH)
                .maxAge(maxAge)
                .httpOnly(true)
                .secure(true)
                .sameSite(NewCookie.SameSite.STRICT)
                .build();
    }
}
