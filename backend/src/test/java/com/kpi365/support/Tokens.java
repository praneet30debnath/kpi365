package com.kpi365.support;

import io.smallrye.jwt.build.Jwt;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** Builds signed access tokens (dev key) for API tests. */
public final class Tokens {

    private Tokens() {}

    public static String bearer(UUID userId, UUID companyId, String email, boolean admin) {
        Set<String> groups = new HashSet<>(Set.of("employee"));
        if (admin) groups.add("admin");
        return "Bearer " + Jwt.subject(userId.toString())
                .upn(email)
                .claim("cid", companyId.toString())
                .groups(groups)
                .sign();
    }

    public static String platformBearer(UUID ownerId, String email) {
        return "Bearer " + Jwt.subject(ownerId.toString())
                .upn(email)
                .groups(Set.of("platform"))
                .sign();
    }
}
