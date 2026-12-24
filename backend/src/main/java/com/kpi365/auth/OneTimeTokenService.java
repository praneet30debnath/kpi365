package com.kpi365.auth;

import com.kpi365.auth.OneTimeToken.Purpose;
import com.kpi365.common.ApiException;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.transaction.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

@ApplicationScoped
public class OneTimeTokenService {

    public static final Duration TTL = Duration.ofHours(48);

    /** Issues a new token (invalidating the user's earlier unused ones of this purpose) and returns the raw value. */
    @Transactional(Transactional.TxType.MANDATORY)
    public String issue(UUID userId, Purpose purpose) {
        Instant now = Instant.now();
        OneTimeToken.update("usedAt = ?1 where userId = ?2 and purpose = ?3 and usedAt is null", now, userId, purpose);
        String raw = Hashing.randomToken();
        OneTimeToken t = new OneTimeToken();
        t.userId = userId;
        t.purpose = purpose;
        t.tokenHash = Hashing.sha256Hex(raw);
        t.expiresAt = now.plus(TTL);
        t.persist();
        return raw;
    }

    /** Marks the token used and returns its user id; rejects unknown, used, expired or wrong-purpose tokens. */
    @Transactional(Transactional.TxType.MANDATORY)
    public UUID consume(String raw, Purpose purpose) {
        if (raw == null || raw.isBlank()) throw invalid();
        OneTimeToken t = OneTimeToken.find("tokenHash", Hashing.sha256Hex(raw)).firstResult();
        if (t == null || t.purpose != purpose || t.usedAt != null || t.expiresAt.isBefore(Instant.now())) {
            throw invalid();
        }
        t.usedAt = Instant.now();
        return t.userId;
    }

    private static ApiException invalid() {
        return ApiException.badRequest("INVALID_TOKEN", "This link is invalid or has expired");
    }
}
