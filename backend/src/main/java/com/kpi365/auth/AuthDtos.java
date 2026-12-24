package com.kpi365.auth;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.kpi365.users.AppUser;

import java.util.UUID;

public final class AuthDtos {

    private AuthDtos() {}

    public record TokenPasswordRequest(String token, String password) {}

    public record EmailRequest(String email) {}

    public record LoginRequest(String email, String password) {}

    public record UserView(UUID id, String name, String email, UUID companyId,
                           @JsonProperty("isAdmin") boolean isAdmin,
                           @JsonProperty("isPlatform") boolean isPlatform) {

        public static UserView of(AppUser u) {
            return new UserView(u.id, u.name, u.email, u.companyId, u.isAdmin, false);
        }

        public static UserView of(PlatformOwner p) {
            return new UserView(p.id, p.name, p.email, null, false, true);
        }
    }

    public record SessionView(String accessToken, UserView user) {}

    /** What the resource needs to build the response: the body plus the raw refresh token for the cookie. */
    public record Session(SessionView view, String refreshToken) {}
}
