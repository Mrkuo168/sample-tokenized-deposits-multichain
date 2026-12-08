package com.sample.tokenizedcash.audit;

/** One audit trail row. before/after are JSON snapshots of the record that changed (null when not applicable). */
public record AuditEntry(
    long id,
    String instructionId,
    String eventType,
    String status,
    String actor,
    long timestamp,
    String detail,
    String txHash,
    String before,
    String after,
    String prevHash,
    String hash) {}
