package com.kpi365.common;

import java.util.Locale;

public final class Emails {

    private Emails() {}

    /** Canonical form used for storage, lookup and uniqueness: trimmed and lower-cased. */
    public static String normalize(String email) {
        return email == null ? null : email.trim().toLowerCase(Locale.ROOT);
    }
}
