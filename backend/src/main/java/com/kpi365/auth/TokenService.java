package com.kpi365.auth;

import com.kpi365.security.CurrentPrincipal;
import com.kpi365.users.AppUser;
import io.smallrye.jwt.build.Jwt;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.transaction.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@ApplicationScoped
public class TokenService {

    public static final Duration REFRESH_TTL = Duration.ofDays(7);

    public String accessToken(AppUser u) {
        Set<String> groups = new HashSet<>();
        groups.add("employee");
        if (u.isAdmin) groups.add("admin");
        return Jwt.subject(u.id.toString())
                .upn(u.email)
                .claim(CurrentPrincipal.COMPANY_CLAIM, u.companyId.toString())
                .groups(groups)
                .sign();
    }

    public String platformAccessToken(PlatformOwner p) {
        return Jwt.subject(p.id.toString())
                .upn(p.email)
                .groups(Set.of("platform"))
                .sign();
    }

    /** Stores a new refresh token and returns the raw value for the cookie. Joins the caller's transaction. */
    @Transactional(Transactional.TxType.MANDATORY)
    public String newRefreshToken(String subjectType, UUID subjectId) {
        String raw = Hashing.randomToken();
        RefreshToken t = new RefreshToken();
        t.subjectType = subjectType;
        t.subjectId = subjectId;
        t.tokenHash = Hashing.sha256Hex(raw);
        t.expiresAt = Instant.now().plus(REFRESH_TTL);
        t.persist();
        return raw;
    }

    /** Revokes and returns the token if it is known, unexpired and not already revoked. */
    @Transactional(Transactional.TxType.MANDATORY)
    public Optional<RefreshToken> consumeRefresh(String raw) {
        if (raw == null || raw.isBlank()) return Optional.empty();
        RefreshToken t = RefreshToken.find("tokenHash", Hashing.sha256Hex(raw)).firstResult();
        if (t == null || t.revokedAt != null || t.expiresAt.isBefore(Instant.now())) return Optional.empty();
        t.revokedAt = Instant.now();
        return Optional.of(t);
    }

    @Transactional(Transactional.TxType.MANDATORY)
    public void revokeAllFor(UUID subjectId) {
        RefreshToken.update("revokedAt = ?1 where subjectId = ?2 and revokedAt is null", Instant.now(), subjectId);
    }
}
