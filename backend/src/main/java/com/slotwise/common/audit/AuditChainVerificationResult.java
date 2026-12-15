package com.slotwise.common.audit;

public record AuditChainVerificationResult(
    boolean valid,
    long entriesVerified,
    Long brokenAtSequence,
    String message
) {}
