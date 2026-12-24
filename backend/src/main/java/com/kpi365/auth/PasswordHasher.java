package com.kpi365.auth;

import at.favre.lib.crypto.bcrypt.BCrypt;
import jakarta.enterprise.context.ApplicationScoped;

import java.nio.charset.StandardCharsets;

@ApplicationScoped
public class PasswordHasher {

    static final int COST = 12;
    /** bcrypt only reads the first 72 bytes; the library rejects longer input outright. */
    public static final int MAX_BYTES = 72;

    public static boolean tooLong(String raw) {
        return raw != null && raw.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES;
    }

    public String hash(String raw) {
        if (tooLong(raw)) throw new IllegalArgumentException("password longer than " + MAX_BYTES + " bytes");
        return BCrypt.withDefaults().hashToString(COST, raw.toCharArray());
    }

    /** False (never an exception) for null or over-long input, so every bad login is an ordinary 401. */
    public boolean matches(String raw, String hash) {
        if (raw == null || hash == null || tooLong(raw)) return false;
        return BCrypt.verifyer().verify(raw.toCharArray(), hash).verified;
    }
}
