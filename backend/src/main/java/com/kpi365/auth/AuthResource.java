package com.kpi365.auth;

import com.kpi365.auth.AuthDtos.EmailRequest;
import com.kpi365.auth.AuthDtos.LoginRequest;
import com.kpi365.auth.AuthDtos.TokenPasswordRequest;
import com.kpi365.auth.AuthDtos.Session;
import com.kpi365.common.ApiException;
import com.kpi365.common.Emails;
import io.vertx.core.http.HttpServerRequest;
import jakarta.annotation.security.PermitAll;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Context;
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
    @Inject LoginRateLimiter limiter;

    @POST
    @Path("/login")
    @Consumes(MediaType.APPLICATION_JSON)
    public Response login(LoginRequest body, @Context HttpServerRequest request) {
        String email = body == null || body.email() == null ? "" : Emails.normalize(body.email());
        String ipKey = LoginRateLimiter.ipKey(clientIp(request));
        String emailKey = LoginRateLimiter.emailKey(email);
        limiter.check(ipKey, emailKey);
        Session s;
        try {
            s = auth.login(body == null ? null : body.email(), body == null ? null : body.password());
        } catch (ApiException e) {
            // only failed sign-ins count, so an office signing in from one address each morning is never blocked
            if (e.status() == 401) limiter.record(ipKey, emailKey);
            throw e;
        }
        limiter.clear(emailKey);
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
    public Response forgotPassword(EmailRequest body, @Context HttpServerRequest request) {
        String email = body == null || body.email() == null ? "" : Emails.normalize(body.email());
        String[] keys = {LoginRateLimiter.ipKey(clientIp(request)), LoginRateLimiter.emailKey("reset:" + email)};
        limiter.check(keys);
        limiter.record(keys); // every request counts: each one can send an email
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

    /** The caller's address; behind Vercel and Railway it comes from X-Forwarded-For (forwarding is enabled). */
    static String clientIp(HttpServerRequest request) {
        return request == null || request.remoteAddress() == null ? "unknown" : request.remoteAddress().hostAddress();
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
