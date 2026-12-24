package com.kpi365.security;

import com.kpi365.common.ApiException;
import jakarta.enterprise.context.RequestScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.jwt.JsonWebToken;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Who is calling, read from the access token. The company id comes only from here. */
@RequestScoped
public class CurrentPrincipal {

    public static final String COMPANY_CLAIM = "cid";

    @Inject JsonWebToken jwt;

    public Optional<UUID> userId() {
        return parse(jwt.getSubject());
    }

    public Optional<UUID> companyId() {
        Object cid = jwt.getClaim(COMPANY_CLAIM);
        return cid == null ? Optional.empty() : parse(cid.toString());
    }

    public boolean isAdmin() {
        return groups().contains("admin");
    }

    public boolean isPlatform() {
        return groups().contains("platform");
    }

    public UUID requireCompanyId() {
        return companyId().orElseThrow(() -> ApiException.forbidden("NO_TENANT", "This action requires a company account"));
    }

    public UUID requireUserId() {
        return userId().orElseThrow(() -> new ApiException(401, "UNAUTHENTICATED", "Not signed in"));
    }

    private Set<String> groups() {
        Set<String> g = jwt.getGroups();
        return g == null ? Set.of() : g;
    }

    private static Optional<UUID> parse(String s) {
        if (s == null || s.isBlank()) return Optional.empty();
        try {
            return Optional.of(UUID.fromString(s.replace("\"", "")));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
