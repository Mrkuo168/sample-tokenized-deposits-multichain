package com.sample.tokenizedcash.csi;

import java.math.BigInteger;

/** CSI fields before the instructionId is derived. */
public record CsiFields(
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
