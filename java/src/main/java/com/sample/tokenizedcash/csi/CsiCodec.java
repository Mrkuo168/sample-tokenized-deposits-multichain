package com.sample.tokenizedcash.csi;

import com.sample.tokenizedcash.domain.Constants;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import org.web3j.crypto.Hash;
import org.web3j.utils.Numeric;

/**
 * Canonical Settlement Instruction derivations. Byte-for-byte equivalent to
 * tokenized-cash/lib/csi.ts and the Solidity SettlementConsumer; checked by
 * ParityVectorsTest against vectors generated from the TypeScript code.
 */
public final class CsiCodec {
  private static final String CSI_TYPE =
      "CanonicalSettlementInstruction(bytes32 instructionId,bytes32 messageDigest,address asset,uint256 amount,"
          + "address fromParty,address toParty,uint64 valueTime,uint64 createdAt,uint64 expiry,uint8 intent,"
          + "uint256 chainId,bytes32 nonce)";
  private static final String DOMAIN_TYPE =
      "EIP712Domain(string name,string version,uint256 chainId,address verifyingContract)";
  private static final byte[] CSI_TYPEHASH = keccak(CSI_TYPE.getBytes(StandardCharsets.US_ASCII));
  private static final byte[] DOMAIN_TYPEHASH = keccak(DOMAIN_TYPE.getBytes(StandardCharsets.US_ASCII));

  private CsiCodec() {}

  /** keccak256(abi.encodePacked("CSI_V1", ...fields)). */
  public static String deriveInstructionId(CsiFields f) {
    byte[] packed = new Packed()
        .string("CSI_V1")
        .bytes32(f.messageDigest())
        .address(f.asset())
        .uint(f.amount(), 256)
        .address(f.fromParty())
        .address(f.toParty())
        .uint(f.valueTime(), 64)
        .uint(f.intent(), 8)
        .uint(f.chainId(), 256)
        .uint(f.createdAt(), 64)
        .uint(f.expiry(), 64)
        .bytes32(f.nonce())
        .toBytes();
    return hex(keccak(packed));
  }

  public static CanonicalSettlementInstruction build(CsiFields f) {
    return new CanonicalSettlementInstruction(deriveInstructionId(f), f.messageDigest(), f.asset(), f.amount(),
        f.fromParty(), f.toParty(), f.valueTime(), f.createdAt(), f.expiry(), f.intent(), f.chainId(), f.nonce());
  }

  /**
   * Stable idempotency key from durable request fields, so retrying the same
   * logical request yields the same key.
   */
  public static String idempotencyKey(String asset, BigInteger amount, String fromParty, String toParty, int intent,
      long chainId, String reference) {
    String refHash = reference == null || reference.isEmpty()
        ? "0x" + "00".repeat(32)
        : keccakUtf8(reference);
    byte[] packed = new Packed()
        .string("CSI_IDEMPOTENCY_V2")
        .address(asset)
        .uint(amount, 256)
        .address(fromParty)
        .address(toParty)
        .uint(intent, 8)
        .uint(chainId, 256)
        .bytes32(refHash)
        .toBytes();
    return hex(keccak(packed));
  }

  /**
   * Idempotency key for a business reference (core-banking funding or debit
   * reference). It leaves out chain, asset and amount on purpose: one reference
   * backs at most one instruction of an intent across Besu and Canton.
   */
  public static String referenceIdempotencyKey(int intent, String reference) {
    return keccakUtf8("CSI_REFERENCE_V3:" + intent + ":" + reference);
  }

  /** Idempotency key from a caller-supplied request id. */
  public static String clientIdempotencyKey(String clientRequestId) {
    return keccakUtf8("CSI_CLIENT_IDEMPOTENCY_V1:" + clientRequestId);
  }

  /** EIP-712 digest of a CSI for the given verifying contract (domain chainId = csi.chainId). */
  public static String hashTypedData(CanonicalSettlementInstruction csi, String verifyingContract) {
    byte[] domainSeparator = keccak(new Packed()
        .word(DOMAIN_TYPEHASH)
        .word(keccak(Constants.DOMAIN_NAME.getBytes(StandardCharsets.UTF_8)))
        .word(keccak(Constants.DOMAIN_VERSION.getBytes(StandardCharsets.UTF_8)))
        .wordUint(BigInteger.valueOf(csi.chainId()), 256)
        .wordAddress(verifyingContract)
        .toBytes());
    byte[] structHash = keccak(new Packed()
        .word(CSI_TYPEHASH)
        .word(Packed.fixed(csi.instructionId(), 32))
        .word(Packed.fixed(csi.messageDigest(), 32))
        .wordAddress(csi.asset())
        .wordUint(csi.amount(), 256)
        .wordAddress(csi.fromParty())
        .wordAddress(csi.toParty())
        .wordUint(BigInteger.valueOf(csi.valueTime()), 64)
        .wordUint(BigInteger.valueOf(csi.createdAt()), 64)
        .wordUint(BigInteger.valueOf(csi.expiry()), 64)
        .wordUint(BigInteger.valueOf(csi.intent()), 8)
        .wordUint(BigInteger.valueOf(csi.chainId()), 256)
        .word(Packed.fixed(csi.nonce(), 32))
        .toBytes());
    byte[] payload = new byte[2 + 32 + 32];
    payload[0] = 0x19;
    payload[1] = 0x01;
    System.arraycopy(domainSeparator, 0, payload, 2, 32);
    System.arraycopy(structHash, 0, payload, 34, 32);
    return hex(keccak(payload));
  }

  public static String keccakUtf8(String text) {
    return hex(keccak(text.getBytes(StandardCharsets.UTF_8)));
  }

  static byte[] keccak(byte[] input) {
    return Hash.sha3(input);
  }

  static String hex(byte[] bytes) {
    return Numeric.toHexString(bytes);
  }
}
