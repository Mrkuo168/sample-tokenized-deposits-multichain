package com.sample.tokenizedcash.service;

/** before/after snapshot written to the audit trail for an instruction state change. */
public record StateChange(String status, String chainRef, String txHash, String failureReason) {}
