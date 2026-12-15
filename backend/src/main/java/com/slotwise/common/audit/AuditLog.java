package com.slotwise.common.audit;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "audit_logs")
@Getter
@Setter
@NoArgsConstructor
public class AuditLog {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Generated(event = EventType.INSERT)
    @Column(name = "sequence_num", nullable = false, insertable = false, updatable = false)
    private Long sequenceNum;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    @Column(name = "event_type", nullable = false, length = 64)
    private String eventType;

    @Column(name = "actor_email", length = 255)
    private String actorEmail;

    @Column(name = "actor_roles", length = 100)
    private String actorRoles;

    @Column(name = "target_type", length = 64)
    private String targetType;

    @Column(name = "target_id", length = 100)
    private String targetId;

    @Column(name = "outcome", nullable = false, length = 20)
    private String outcome;

    @Column(name = "client_ip", length = 64)
    private String clientIp;

    @Column(name = "details", length = 500)
    private String details;

    @Column(name = "prev_hash", nullable = false, length = 64)
    private String prevHash;

    @Column(name = "entry_hash", nullable = false, unique = true, length = 64)
    private String entryHash;
}
