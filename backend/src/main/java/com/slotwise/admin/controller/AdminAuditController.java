package com.slotwise.admin.controller;

import com.slotwise.common.audit.AuditChainVerificationResult;
import com.slotwise.common.audit.AuditLog;
import com.slotwise.common.audit.AuditLogService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/admin/audit-logs")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class AdminAuditController {

    private final AuditLogService auditLogService;

    @GetMapping
    public ResponseEntity<List<AuditLog>> getRecentAuditLogs() {
        return ResponseEntity.ok(auditLogService.getRecentLogs());
    }

    @GetMapping("/verify")
    public ResponseEntity<AuditChainVerificationResult> verifyAuditLogChain() {
        return ResponseEntity.ok(auditLogService.verifyChain());
    }
}
