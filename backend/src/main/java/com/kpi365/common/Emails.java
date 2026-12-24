package com.kpi365.common;

import java.util.Locale;
import java.util.regex.Pattern;

public final class Emails {

    private static final Pattern SHAPE = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    private Emails() {}

    /** A light shape check on an already-normalized email. */
    public static boolean looksValid(String normalized) {
        return normalized != null && SHAPE.matcher(normalized).matches();
    }

    /** Canonical form used for storage, lookup and uniqueness: trimmed and lower-cased. */
    public static String normalize(String email) {
        return email == null ? null : email.trim().toLowerCase(Locale.ROOT);
    }
}
