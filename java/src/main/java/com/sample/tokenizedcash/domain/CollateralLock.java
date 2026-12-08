package com.sample.tokenizedcash.domain;

import java.math.BigInteger;

/** Off-chain collateral lock backing a mint (one per MINT_ONLY instruction). */
public record CollateralLock(
    String instructionId,
    CollateralStatus status,
    String currency,
    BigInteger cadAmount,
    BigInteger releasedAmount,
    String accountRef,
    String reference,
    long lockedAt,
    Long releasedAt,
    long updatedAt) {}
