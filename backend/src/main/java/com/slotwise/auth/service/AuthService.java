package com.slotwise.auth.service;

import com.slotwise.auth.dto.AuthenticationResponse;
import com.slotwise.auth.dto.LoginRequest;
import com.slotwise.auth.dto.RegisterRequest;
import com.slotwise.common.audit.AuditLogService;
import com.slotwise.common.exception.AccountLockedException;
import com.slotwise.common.security.InputSanitizer;
import com.slotwise.common.security.JwtService;
import com.slotwise.common.security.SecurityUser;
import com.slotwise.user.entity.Role;
import com.slotwise.user.entity.User;
import com.slotwise.user.repository.RoleRepository;
import com.slotwise.user.repository.UserRepository;
import io.jsonwebtoken.JwtException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.ZonedDateTime;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class AuthService {

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final AuthenticationManager authenticationManager;
    private final RefreshTokenService refreshTokenService;
    private final InputSanitizer inputSanitizer;
    private final AuditLogService auditLogService;

    @Value("${application.security.lockout.max-attempts:5}")
    private int maxFailedAttempts;

    @Value("${application.security.lockout.duration-minutes:15}")
    private int lockoutDurationMinutes;

    @Transactional
    public AuthenticationResponse register(RegisterRequest request) {
        String normalizedEmail = inputSanitizer.sanitizeEmail(request.email());
        String sanitizedFullName = inputSanitizer.sanitizePlainText(request.fullName());
        if (sanitizedFullName == null || sanitizedFullName.length() < 2) {
            throw new IllegalArgumentException("Full name must be at least 2 characters.");
        }

        if (userRepository.findByEmail(normalizedEmail).isPresent()) {
            throw new IllegalArgumentException("Email is already registered.");
        }

        Role studentRole = roleRepository.findByName("STUDENT")
                .orElseGet(() -> {
                    Role newRole = new Role();
                    newRole.setName("STUDENT");
                    return roleRepository.save(newRole);
                });

        User user = new User();
        user.setFullName(sanitizedFullName);
        user.setEmail(normalizedEmail);
        user.setPasswordHash(passwordEncoder.encode(request.password()));
        user.setAccountStatus("ACTIVE");
        user.setFailedLoginAttempts(0);
        user.setTokenVersion(0);
        user.setRoles(Set.of(studentRole));

        User savedUser = userRepository.save(user);
        SecurityUser securityUser = new SecurityUser(savedUser);

        String jwtToken = jwtService.generateToken(securityUser);
        String refreshToken = refreshTokenService.createRefreshToken(savedUser);
        Set<String> roleNames = savedUser.getRoles().stream()
                .map(Role::getName)
                .collect(Collectors.toSet());

        auditLogService.record(
                "AUTH_REGISTER",
                savedUser,
                "USER",
                savedUser.getId().toString(),
                "SUCCESS",
                "Registered user with STUDENT role"
        );

        return new AuthenticationResponse(
                jwtToken,
                savedUser.getId(),
                savedUser.getEmail(),
                savedUser.getFullName(),
                roleNames,
                refreshToken,
                jwtService.getAccessExpirationSeconds()
        );
    }

    @Transactional(noRollbackFor = { AuthenticationException.class, AccountLockedException.class })
    public AuthenticationResponse login(LoginRequest request) {
        String normalizedEmail = inputSanitizer.sanitizeEmail(request.email());
        ZonedDateTime now = ZonedDateTime.now();

        User existingUser = userRepository.findByEmail(normalizedEmail).orElse(null);
        if (existingUser != null && existingUser.getLockedUntil() != null) {
            if (existingUser.getLockedUntil().isAfter(now)) {
                auditLogService.record(
                        "AUTH_ACCOUNT_LOCKED",
                        existingUser,
                        "USER",
                        existingUser.getId().toString(),
                        "DENIED",
                        "Login attempted while account is locked"
                );
                throw new AccountLockedException("Account is temporarily locked due to multiple failed login attempts. Please try again later.");
            }
            existingUser.setLockedUntil(null);
            existingUser.setFailedLoginAttempts(0);
            userRepository.saveAndFlush(existingUser);
        }

        try {
            authenticationManager.authenticate(
                    new UsernamePasswordAuthenticationToken(normalizedEmail, request.password())
            );
        } catch (AuthenticationException ex) {
            if (existingUser != null) {
                int attempts = (existingUser.getFailedLoginAttempts() != null ? existingUser.getFailedLoginAttempts() : 0) + 1;
                existingUser.setFailedLoginAttempts(attempts);
                boolean lockedNow = false;
                if (attempts >= maxFailedAttempts) {
                    existingUser.setLockedUntil(now.plusMinutes(lockoutDurationMinutes));
                    lockedNow = true;
                    log.warn("Account temporarily locked for userId={} after {} failed login attempts", existingUser.getId(), attempts);
                }
                userRepository.saveAndFlush(existingUser);

                auditLogService.record(
                        "AUTH_LOGIN_FAILURE",
                        existingUser,
                        "USER",
                        existingUser.getId().toString(),
                        "FAILURE",
                        "Invalid credentials (attempt " + attempts + ")"
                );
                if (lockedNow) {
                    auditLogService.record(
                            "AUTH_ACCOUNT_LOCKED",
                            existingUser,
                            "USER",
                            existingUser.getId().toString(),
                            "DENIED",
                            "Account locked after " + attempts + " failed login attempts"
                    );
                }
            } else {
                auditLogService.record(
                        "AUTH_LOGIN_FAILURE",
                        normalizedEmail,
                        null,
                        "USER",
                        null,
                        "FAILURE",
                        "Invalid credentials for unknown account"
                );
            }
            throw new BadCredentialsException("Invalid email or password");
        }

        User user = existingUser != null ? existingUser : userRepository.findByEmail(normalizedEmail)
                .orElseThrow(() -> new BadCredentialsException("Invalid email or password"));

        if ((user.getFailedLoginAttempts() != null && user.getFailedLoginAttempts() != 0) || user.getLockedUntil() != null) {
            user.setFailedLoginAttempts(0);
            user.setLockedUntil(null);
            user = userRepository.save(user);
        }

        SecurityUser securityUser = new SecurityUser(user);
        String jwtToken = jwtService.generateToken(securityUser);
        String refreshToken = refreshTokenService.createRefreshToken(user);

        Set<String> roleNames = user.getRoles().stream()
                .map(Role::getName)
                .collect(Collectors.toSet());

        auditLogService.record(
                "AUTH_LOGIN_SUCCESS",
                user,
                "USER",
                user.getId().toString(),
                "SUCCESS",
                "User authenticated"
        );

        return new AuthenticationResponse(
                jwtToken,
                user.getId(),
                user.getEmail(),
                user.getFullName(),
                roleNames,
                refreshToken,
                jwtService.getAccessExpirationSeconds()
        );
    }

    @Transactional
    public void logout(String rawRefreshToken, String authorizationHeader, Authentication authentication) {
        User authenticatedUser = null;
        if (authentication != null && authentication.getName() != null) {
            authenticatedUser = userRepository.findByEmail(inputSanitizer.sanitizeEmail(authentication.getName())).orElse(null);
        } else if (authorizationHeader != null && authorizationHeader.startsWith("Bearer ")) {
            String jwt = authorizationHeader.substring(7);
            try {
                String email = jwtService.extractUsername(jwt);
                if (email != null) {
                    User candidate = userRepository.findByEmail(inputSanitizer.sanitizeEmail(email)).orElse(null);
                    if (candidate != null && jwtService.isTokenValid(jwt, new SecurityUser(candidate))) {
                        authenticatedUser = candidate;
                    }
                }
            } catch (JwtException | IllegalArgumentException ex) {
                log.warn("Ignoring invalid bearer token during logout ({})", ex.getClass().getSimpleName());
            }
        }

        Optional<User> revokedActor = refreshTokenService.revokeUserTokensAndReturnActor(rawRefreshToken, authenticatedUser);
        User actor = revokedActor.orElse(null);
        auditLogService.record(
                "AUTH_LOGOUT",
                actor,
                "SESSION",
                actor != null ? actor.getId().toString() : null,
                "SUCCESS",
                actor != null ? "Session tokens revoked on logout" : "Logout completed"
        );
    }
}
