package com.slotwise.auth.service;

import com.slotwise.auth.dto.AuthenticationResponse;
import com.slotwise.auth.entity.RefreshToken;
import com.slotwise.auth.repository.RefreshTokenRepository;
import com.slotwise.common.audit.AuditLogService;
import com.slotwise.common.exception.InvalidTokenException;
import com.slotwise.common.security.JwtService;
import com.slotwise.common.security.SecurityUser;
import com.slotwise.user.entity.Role;
import com.slotwise.user.entity.User;
import com.slotwise.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class RefreshTokenService {

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final int TOKEN_BYTE_LENGTH = 32; // 256 bits

    private final RefreshTokenRepository refreshTokenRepository;
    private final UserRepository userRepository;
    private final JwtService jwtService;
    private final AuditLogService auditLogService;

    @Value("${application.security.jwt.refresh-expiration:604800000}")
    private long refreshExpirationMs;

    @Transactional
    public String createRefreshToken(User user) {
        UUID familyId = UUID.randomUUID();
        ZonedDateTime now = ZonedDateTime.now();
        String rawToken = generateRawToken();

        RefreshToken entity = new RefreshToken();
        entity.setUser(user);
        entity.setTokenHash(hashToken(rawToken));
        entity.setFamilyId(familyId);
        entity.setExpiresAt(now.plus(refreshExpirationMs, ChronoUnit.MILLIS));
        refreshTokenRepository.save(entity);

        return rawToken;
    }

    @Transactional(noRollbackFor = InvalidTokenException.class)
    public AuthenticationResponse rotateRefreshToken(String rawRefreshToken) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            throw new InvalidTokenException("Invalid refresh token.");
        }

        String incomingHash = hashToken(rawRefreshToken);
        RefreshToken existing = refreshTokenRepository.findByTokenHash(incomingHash)
                .orElseThrow(() -> new InvalidTokenException("Invalid refresh token."));

        ZonedDateTime now = ZonedDateTime.now();
        User user = existing.getUser();

        // Reuse detection: replay of an already-revoked token compromises the entire family
        if (existing.getRevokedAt() != null) {
            refreshTokenRepository.revokeAllActiveByFamilyId(existing.getFamilyId(), now);
            user.setTokenVersion((user.getTokenVersion() != null ? user.getTokenVersion() : 0) + 1);
            userRepository.saveAndFlush(user);
            log.warn("Refresh token reuse detected for userId={} familyId={}", user.getId(), existing.getFamilyId());
            auditLogService.record(
                    "AUTH_TOKEN_REUSE_DETECTED",
                    user,
                    "REFRESH_TOKEN_FAMILY",
                    existing.getFamilyId().toString(),
                    "DENIED",
                    "Revoked refresh token replayed; token family invalidated"
            );
            throw new InvalidTokenException("Refresh token has been revoked.");
        }

        if (!existing.getExpiresAt().isAfter(now)) {
            throw new InvalidTokenException("Refresh token has expired.");
        }

        if (!"ACTIVE".equals(user.getAccountStatus())) {
            throw new InvalidTokenException("Account is not active.");
        }

        String newRawToken = generateRawToken();
        String newHash = hashToken(newRawToken);

        existing.setRevokedAt(now);
        existing.setReplacedByHash(newHash);
        refreshTokenRepository.save(existing);

        RefreshToken replacement = new RefreshToken();
        replacement.setUser(user);
        replacement.setTokenHash(newHash);
        replacement.setFamilyId(existing.getFamilyId());
        replacement.setExpiresAt(now.plus(refreshExpirationMs, ChronoUnit.MILLIS));
        refreshTokenRepository.save(replacement);

        SecurityUser securityUser = new SecurityUser(user);
        String accessToken = jwtService.generateToken(securityUser);
        Set<String> roleNames = user.getRoles().stream()
                .map(Role::getName)
                .collect(Collectors.toSet());

        auditLogService.record(
                "AUTH_TOKEN_REFRESH",
                user,
                "REFRESH_TOKEN_FAMILY",
                existing.getFamilyId().toString(),
                "SUCCESS",
                "Refresh token rotated"
        );

        return new AuthenticationResponse(
                accessToken,
                user.getId(),
                user.getEmail(),
                user.getFullName(),
                roleNames,
                newRawToken,
                jwtService.getAccessExpirationSeconds()
        );
    }

    @Transactional
    public void revokeUserTokens(String rawRefreshToken, User user) {
        revokeUserTokensAndReturnActor(rawRefreshToken, user);
    }

    @Transactional
    public Optional<User> revokeUserTokensAndReturnActor(String rawRefreshToken, User user) {
        ZonedDateTime now = ZonedDateTime.now();
        User targetUser = user;

        if (rawRefreshToken != null && !rawRefreshToken.isBlank()) {
            Optional<RefreshToken> tokenOpt = refreshTokenRepository.findByTokenHash(hashToken(rawRefreshToken));
            if (tokenOpt.isPresent()) {
                RefreshToken token = tokenOpt.get();
                User tokenOwner = token.getUser();
                if (targetUser == null) {
                    targetUser = tokenOwner;
                }
                if (targetUser.getId().equals(tokenOwner.getId()) && token.getRevokedAt() == null) {
                    token.setRevokedAt(now);
                    refreshTokenRepository.save(token);
                }
            }
        }

        if (targetUser != null) {
            refreshTokenRepository.revokeAllActiveByUserId(targetUser.getId(), now);
            targetUser.setTokenVersion((targetUser.getTokenVersion() != null ? targetUser.getTokenVersion() : 0) + 1);
            userRepository.saveAndFlush(targetUser);
        }
        return Optional.ofNullable(targetUser);
    }

    private String generateRawToken() {
        byte[] bytes = new byte[TOKEN_BYTE_LENGTH];
        SECURE_RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public String hashToken(String rawToken) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(rawToken.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
        }
    }
}
