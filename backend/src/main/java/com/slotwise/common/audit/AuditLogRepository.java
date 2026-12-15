package com.slotwise.common.audit;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface AuditLogRepository extends JpaRepository<AuditLog, UUID> {

    Optional<AuditLog> findTopByOrderBySequenceNumDesc();

    List<AuditLog> findAllByOrderBySequenceNumAsc();

    List<AuditLog> findTop50ByOrderBySequenceNumDesc();
}
