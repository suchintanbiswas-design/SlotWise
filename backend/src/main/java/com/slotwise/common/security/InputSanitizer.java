package com.slotwise.common.security;

import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.regex.Pattern;

@Component
public class InputSanitizer {

    private static final Pattern CONTROL_CHARS_EXCEPT_WHITESPACE =
            Pattern.compile("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\u007F]");
    private static final Pattern ANY_CONTROL_CHAR =
            Pattern.compile("[\\u0000-\\u001F\\u007F]");
    private static final Pattern HTML_TAG_PATTERN =
            Pattern.compile("<[^>]*>");
    private static final Pattern ANGLE_BRACKETS_PATTERN =
            Pattern.compile("[<>]");

    public String sanitizePlainText(String input) {
        if (input == null) {
            return null;
        }
        String cleaned = CONTROL_CHARS_EXCEPT_WHITESPACE.matcher(input).replaceAll("");
        cleaned = HTML_TAG_PATTERN.matcher(cleaned).replaceAll("");
        cleaned = ANGLE_BRACKETS_PATTERN.matcher(cleaned).replaceAll("");
        return cleaned.trim();
    }

    public String sanitizeEmail(String email) {
        if (email == null) {
            return null;
        }
        if (ANY_CONTROL_CHAR.matcher(email).find()) {
            throw new IllegalArgumentException("Email contains invalid characters.");
        }
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
