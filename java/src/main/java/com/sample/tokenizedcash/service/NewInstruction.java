package com.sample.tokenizedcash.service;

import com.sample.tokenizedcash.domain.ChainKind;
import java.math.BigInteger;

/**
 * Input for one CSI.
 *
 * @param asset Besu: token address; Canton: instrument symbol (optional)
 * @param fromParty Besu: address (empty for mints); Canton: party id
 * @param createdAtSeconds CSI createdAt/valueTime; null = now. Fixed by callers that need a deterministic id.
 */
public record NewInstruction(
    ChainKind chain,
    int intent,
    String entity,
    String asset,
    String fromParty,
    String toParty,
    BigInteger amount,
    String messageDigest,
    String nonce,
    String idempotencyKey,
    String reference,
    Long ttlSeconds,
    Long createdAtSeconds) {}
