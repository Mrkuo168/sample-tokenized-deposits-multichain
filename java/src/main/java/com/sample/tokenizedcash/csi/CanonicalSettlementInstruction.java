package com.sample.tokenizedcash.csi;

import java.math.BigInteger;

/** The EIP-712 struct the bank signs and SettlementConsumer verifies on Besu. */
public record CanonicalSettlementInstruction(
    String instructionId,
    String messageDigest,
    String asset,
    BigInteger amount,
    String fromParty,
    String toParty,
    long valueTime,
    long createdAt,
    long expiry,
    int intent,
    long chainId,
    String nonce) {}
