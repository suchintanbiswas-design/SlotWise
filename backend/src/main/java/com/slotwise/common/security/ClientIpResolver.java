package com.slotwise.common.security;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@Component
@RequiredArgsConstructor
public class ClientIpResolver {

    private static final int MAX_IP_LENGTH = 64;

    private final InputSanitizer inputSanitizer;

    public String resolveCurrentClientIp() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (attributes instanceof ServletRequestAttributes servletAttributes) {
            return resolve(servletAttributes.getRequest());
        }
        return null;
    }

    public String resolve(HttpServletRequest request) {
        if (request == null) {
            return null;
        }
        String candidate = null;
        String forwardedFor = request.getHeader("X-Forwarded-For");
        if (forwardedFor != null && !forwardedFor.isBlank()) {
            int commaIdx = forwardedFor.indexOf(',');
            candidate = commaIdx >= 0 ? forwardedFor.substring(0, commaIdx) : forwardedFor;
        } else {
            candidate = request.getRemoteAddr();
        }

        String sanitized = inputSanitizer.sanitizePlainText(candidate);
        if (sanitized == null || sanitized.isBlank()) {
            return null;
        }
        return sanitized.length() > MAX_IP_LENGTH ? sanitized.substring(0, MAX_IP_LENGTH) : sanitized;
    }
}
