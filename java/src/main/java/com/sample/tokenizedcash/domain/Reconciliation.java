package com.sample.tokenizedcash.domain;

import java.math.BigInteger;

/** Proves a confirmed burn against released collateral and the posted MXN payout. */
public record Reconciliation(
    String instructionId,
    ReconciliationStatus status,
    BigInteger burnAmount,
    BigInteger collateralReleased,
    BigInteger mxnPosted,
    long fxRate,
    String burnTxHash,
    String mintInstructionId,
    String collateralAccountRef,
    long reconciledAt) {}
