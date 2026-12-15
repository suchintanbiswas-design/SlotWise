package com.slotwise.common.audit;

import com.slotwise.common.security.ClientIpResolver;
import com.slotwise.common.security.SecretRedactor;
import com.slotwise.user.entity.Role;
import com.slotwise.user.entity.User;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class AuditLogService {

    private static final String GENESIS_PREV_HASH = "GENESIS";

    private final AuditLogRepository auditLogRepository;
    private final AuditLogAppender auditLogAppender;
    private final ClientIpResolver clientIpResolver;
    private final ReentrantLock chainLock = new ReentrantLock();

    public AuditLog record(
            String eventType,
            User actor,
            String targetType,
            String targetId,
            String outcome,
            String details) {
        String email = actor != null ? actor.getEmail() : null;
        String roles = formatRoles(actor);
        return record(eventType, email, roles, targetType, targetId, outcome, details);
    }

    public AuditLog record(
            String eventType,
            String actorEmail,
            String actorRoles,
            String targetType,
            String targetId,
            String outcome,
            String details) {
        String clientIp = clientIpResolver.resolveCurrentClientIp();
        return record(eventType, actorEmail, actorRoles, targetType, targetId, outcome, clientIp, details);
    }

    public AuditLog record(
            String eventType,
            String actorEmail,
            String actorRoles,
            String targetType,
            String targetId,
            String outcome,
            String clientIp,
            String details) {

        String boundedEventType = truncate(eventType, 64);
        String boundedActorEmail = truncate(actorEmail, 255);
        String boundedActorRoles = truncate(actorRoles, 100);
        String boundedTargetType = truncate(targetType, 64);
        String boundedTargetId = truncate(targetId, 100);
        String boundedOutcome = truncate(outcome, 20);
        String boundedClientIp = truncate(clientIp, 64);
        String redactedDetails = SecretRedactor.redact(details);

        chainLock.lock();
        try {
            return auditLogAppender.appendInNewTransaction(
                    boundedEventType,
                    boundedActorEmail,
                    boundedActorRoles,
                    boundedTargetType,
                    boundedTargetId,
                    boundedOutcome,
                    boundedClientIp,
                    redactedDetails
            );
        } finally {
            chainLock.unlock();
        }
    }

    @Transactional(readOnly = true)
    public List<AuditLog> getRecentLogs() {
        return auditLogRepository.findTop50ByOrderBySequenceNumDesc();
    }

    @Transactional(readOnly = true)
    public AuditChainVerificationResult verifyChain() {
        List<AuditLog> entries = auditLogRepository.findAllByOrderBySequenceNumAsc();
        if (entries.isEmpty()) {
            return new AuditChainVerificationResult(true, 0L, null, "Audit log chain is empty and valid.");
        }

        String expectedPrevHash = GENESIS_PREV_HASH;
        long verifiedCount = 0L;

        for (AuditLog entry : entries) {
            if (!expectedPrevHash.equals(entry.getPrevHash())) {
                return new AuditChainVerificationResult(
                        false,
                        verifiedCount,
                        entry.getSequenceNum(),
                        "Chain link mismatch at sequence " + entry.getSequenceNum()
                );
            }

            Instant occurredAtMillis = entry.getOccurredAt().truncatedTo(ChronoUnit.MILLIS);
            String recomputedHash = computeEntryHash(
                    occurredAtMillis,
                    entry.getEventType(),
                    entry.getActorEmail(),
                    entry.getActorRoles(),
                    entry.getTargetType(),
                    entry.getTargetId(),
                    entry.getOutcome(),
                    entry.getClientIp(),
                    entry.getDetails(),
                    entry.getPrevHash()
            );

            if (!recomputedHash.equals(entry.getEntryHash())) {
                return new AuditChainVerificationResult(
                        false,
                        verifiedCount,
                        entry.getSequenceNum(),
                        "Entry hash mismatch at sequence " + entry.getSequenceNum()
                );
            }

            verifiedCount++;
            expectedPrevHash = entry.getEntryHash();
        }

        return new AuditChainVerificationResult(
                true,
                verifiedCount,
                null,
                "Verified " + verifiedCount + " audit log entries."
        );
    }

    public String resolveClientIp(HttpServletRequest request) {
        return clientIpResolver.resolve(request);
    }

    public static String computeEntryHash(
            Instant timestamp,
            String eventType,
            String actorEmail,
            String actorRoles,
            String targetType,
            String targetId,
            String outcome,
            String clientIp,
            String redactedDetails,
            String prevHash) {
        String payload = DateTimeFormatter.ISO_INSTANT.format(timestamp)
                + "|" + safe(eventType)
                + "|" + safe(actorEmail)
                + "|" + safe(actorRoles)
                + "|" + safe(targetType)
                + "|" + safe(targetId)
                + "|" + safe(outcome)
                + "|" + safe(clientIp)
                + "|" + safe(redactedDetails)
                + "|" + prevHash;
        return sha256Hex(payload);
    }

    public static String formatRoles(User user) {
        if (user == null || user.getRoles() == null || user.getRoles().isEmpty()) {
            return null;
        }
        return user.getRoles().stream()
                .map(Role::getName)
                .filter(Objects::nonNull)
                .sorted()
                .collect(Collectors.joining(","));
    }

    private static String safe(String value) {
        return value != null ? value : "";
    }

    private static String truncate(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        return value.length() > maxLength ? value.substring(0, maxLength) : value;
    }

    private static String sha256Hex(String payload) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(payload.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
        }
    }
}
