package com.sample.tokenizedcash.domain;

import java.math.BigInteger;

/** Off-chain MXN payout for a redemption (one per BURN_ONLY instruction), with its FX snapshot. */
public record RedemptionPosting(
    String instructionId,
    PostingStatus status,
    BigInteger cadAmount,
    long fxRate,
    String fxSource,
    long fxTimestamp,
    BigInteger mxnAmount,
    String beneficiary,
    String reference,
    long createdAt,
    long updatedAt,
    Long postedAt) {}
