package com.slotwise.common.audit;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

@Component
@RequiredArgsConstructor
class AuditLogAppender {

    private static final String GENESIS_PREV_HASH = "GENESIS";

    private final AuditLogRepository auditLogRepository;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public AuditLog appendInNewTransaction(
            String eventType,
            String actorEmail,
            String actorRoles,
            String targetType,
            String targetId,
            String outcome,
            String clientIp,
            String redactedDetails) {

        Instant timestamp = Instant.now().truncatedTo(ChronoUnit.MILLIS);

        String prevHash = auditLogRepository.findTopByOrderBySequenceNumDesc()
                .map(AuditLog::getEntryHash)
                .orElse(GENESIS_PREV_HASH);

        String entryHash = AuditLogService.computeEntryHash(
                timestamp,
                eventType,
                actorEmail,
                actorRoles,
                targetType,
                targetId,
                outcome,
                clientIp,
                redactedDetails,
                prevHash
        );

        AuditLog logEntry = new AuditLog();
        logEntry.setOccurredAt(timestamp);
        logEntry.setEventType(eventType);
        logEntry.setActorEmail(actorEmail);
        logEntry.setActorRoles(actorRoles);
        logEntry.setTargetType(targetType);
        logEntry.setTargetId(targetId);
        logEntry.setOutcome(outcome);
        logEntry.setClientIp(clientIp);
        logEntry.setDetails(redactedDetails);
        logEntry.setPrevHash(prevHash);
        logEntry.setEntryHash(entryHash);

        return auditLogRepository.saveAndFlush(logEntry);
    }
}
