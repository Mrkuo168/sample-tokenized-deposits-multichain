package com.sample.tokenizedcash.domain;

import java.math.BigInteger;

/**
 * One Canonical Settlement Instruction and its processing state. Field names
 * follow the TypeScript InstructionRecord so API responses stay compatible.
 *
 * <p>On Canton the CSI's address-typed fields (asset, fromParty, toParty) hold
 * keccak-derived addresses of the native values, which travel alongside in the
 * canton* fields, so one EIP-712 envelope is signed for both ledgers.
 */
public record InstructionRecord(
    String instructionId,
    LifecycleStatus status,
    ChainKind chain,
    String entity,
    int intent,
    String asset,
    BigInteger amount,
    String fromParty,
    String toParty,
    long valueTime,
    long createdAt,
    long expiry,
    long chainId,
    String nonce,
    String messageDigest,
    String signature,
    String signer,
    String txHash,
    String chainRef,
    String cantonAsset,
    String cantonFromParty,
    String cantonToParty,
    Long fxRate,
    String fxSource,
    Long fxTimestamp,
    BigInteger mxnAmount,
    String idempotencyKey,
    String reference,
    String failureReason,
    long updatedAt,
    long createdTimestamp) {

  public InstructionRecord withSignature(String newSignature, String newSigner) {
    return new InstructionRecord(instructionId, status, chain, entity, intent, asset, amount, fromParty, toParty,
        valueTime, createdAt, expiry, chainId, nonce, messageDigest, newSignature, newSigner, txHash, chainRef,
        cantonAsset, cantonFromParty, cantonToParty, fxRate, fxSource, fxTimestamp, mxnAmount, idempotencyKey,
        reference, failureReason, updatedAt, createdTimestamp);
  }

  public InstructionRecord withFx(long rate, String source, long timestamp, BigInteger mxn) {
    return new InstructionRecord(instructionId, status, chain, entity, intent, asset, amount, fromParty, toParty,
        valueTime, createdAt, expiry, chainId, nonce, messageDigest, signature, signer, txHash, chainRef,
        cantonAsset, cantonFromParty, cantonToParty, rate, source, timestamp, mxn, idempotencyKey,
        reference, failureReason, updatedAt, createdTimestamp);
  }
}
