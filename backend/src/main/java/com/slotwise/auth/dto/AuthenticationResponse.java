package com.slotwise.auth.dto;

import java.util.Set;
import java.util.UUID;

public record AuthenticationResponse(
    String token,
    UUID id,
    String email,
    String fullName,
    Set<String> roles,
    String refreshToken,
    long expiresIn
) {
    public AuthenticationResponse(
        String token,
        UUID id,
        String email,
        String fullName,
        Set<String> roles
    ) {
        this(token, id, email, fullName, roles, null, 0L);
    }
}
