package com.slotwise.common.security;

import java.util.regex.Pattern;

public final class SecretRedactor {

    private static final int MAX_DETAILS_LENGTH = 500;

    private static final Pattern BEARER_PATTERN =
            Pattern.compile("(?i)\\bBearer\\s+[A-Za-z0-9._~+/=-]+");
    private static final Pattern RAW_JWT_PATTERN =
            Pattern.compile("eyJ[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]*");
    private static final Pattern KV_SECRET_PATTERN =
            Pattern.compile("(?i)(password|secret|refresh_token|refreshToken|token|authorization)\\s*[:=]\\s*(?:\"[^\"]*\"|'[^']*'|Bearer\\s+\\S+|\\S+)");

    private SecretRedactor() {
    }

    public static String redact(String input) {
        if (input == null) {
            return null;
        }
        String sanitized = BEARER_PATTERN.matcher(input).replaceAll("Bearer [REDACTED]");
        sanitized = RAW_JWT_PATTERN.matcher(sanitized).replaceAll("[REDACTED_JWT]");
        sanitized = KV_SECRET_PATTERN.matcher(sanitized).replaceAll("$1=[REDACTED]");
        if (sanitized.length() > MAX_DETAILS_LENGTH) {
            return sanitized.substring(0, MAX_DETAILS_LENGTH);
        }
        return sanitized;
    }
}
