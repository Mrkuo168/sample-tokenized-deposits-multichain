package com.sample.tokenizedcash.csi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sample.tokenizedcash.domain.Constants;
import java.math.BigInteger;
import org.junit.jupiter.api.Test;

/** Behavioural tests ported from tokenized-cash/lib/csi.test.ts. */
class CsiCodecTest {
  static final CsiFields P = new CsiFields(CsiCodec.keccakUtf8("test-payment-001"),
      "0x1234567890abcdef1234567890abcdef12345678", BigInteger.TEN.pow(18),
      "0xaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", "0xbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb", 1700000000L,
      1700000000L, 1700003600L, 0, Constants.CHAIN_ID, "0x" + "cc".repeat(32));

  static CsiFields withAmount(BigInteger amount) {
    return new CsiFields(P.messageDigest(), P.asset(), amount, P.fromParty(), P.toParty(), P.valueTime(),
        P.createdAt(), P.expiry(), P.intent(), P.chainId(), P.nonce());
  }

  @Test
  void instructionIdIsDeterministicBytes32AndFieldSensitive() {
    String id = CsiCodec.deriveInstructionId(P);
    assertThat(id).matches("^0x[0-9a-f]{64}$").isEqualTo(CsiCodec.deriveInstructionId(P));
    assertThat(CsiCodec.deriveInstructionId(withAmount(BigInteger.TWO.multiply(BigInteger.TEN.pow(18)))))
        .isNotEqualTo(id);
  }

  @Test
  void buildCsiCarriesTheDerivedId() {
    CanonicalSettlementInstruction csi = CsiCodec.build(P);
    assertThat(csi.instructionId()).isEqualTo(CsiCodec.deriveInstructionId(P));
    assertThat(csi.chainId()).isEqualTo(Constants.CHAIN_ID);
  }

  @Test
  void typedDataIsDomainSeparated() {
    CanonicalSettlementInstruction csi = CsiCodec.build(P);
    String d1 = CsiCodec.hashTypedData(csi, "0xcccccccccccccccccccccccccccccccccccccccc");
    assertThat(d1).matches("^0x[0-9a-f]{64}$");
    assertThat(CsiCodec.hashTypedData(csi, "0xdddddddddddddddddddddddddddddddddddddddd")).isNotEqualTo(d1);
  }

  @Test
  void idempotencyKeysAreStableAndSeparated() {
    String k1 = CsiCodec.idempotencyKey(P.asset(), P.amount(), P.fromParty(), P.toParty(), 0, P.chainId(), "ref-123");
    assertThat(CsiCodec.idempotencyKey(P.asset(), P.amount(), P.fromParty(), P.toParty(), 0, P.chainId(), "ref-123"))
        .isEqualTo(k1);
    assertThat(CsiCodec.idempotencyKey(P.asset(), P.amount(), P.fromParty(), P.toParty(), 0, P.chainId(), "ref-456"))
        .isNotEqualTo(k1);
    assertThat(CsiCodec.idempotencyKey(P.asset(), P.amount().add(BigInteger.ONE), P.fromParty(), P.toParty(), 0,
        P.chainId(), "ref-123")).isNotEqualTo(k1);
    assertThat(CsiCodec.clientIdempotencyKey("req-abc")).isNotEqualTo(CsiCodec.clientIdempotencyKey("req-xyz"));
    assertThat(CsiCodec.referenceIdempotencyKey(0, "CORE-REF-1"))
        .isNotEqualTo(CsiCodec.referenceIdempotencyKey(2, "CORE-REF-1"))
        .isNotEqualTo(CsiCodec.referenceIdempotencyKey(0, "CORE-REF-2"));
  }

  @Test
  void rejectsMalformedFields() {
    CsiFields bad = new CsiFields(P.messageDigest(), "0x1234", P.amount(), P.fromParty(), P.toParty(), P.valueTime(),
        P.createdAt(), P.expiry(), P.intent(), P.chainId(), P.nonce());
    assertThatThrownBy(() -> CsiCodec.deriveInstructionId(bad)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> CsiCodec.deriveInstructionId(withAmount(BigInteger.ONE.negate())))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void rejectsHighSSignatures() {
    var signer = new com.sample.tokenizedcash.signer.LocalKeySigner("0x" + "01".repeat(31) + "02");
    String digest = "0x" + "11".repeat(32);
    byte[] sig = org.web3j.utils.Numeric.hexStringToByteArray(signer.signDigest(digest));
    BigInteger n = org.web3j.crypto.Sign.CURVE_PARAMS.getN();
    BigInteger s = new BigInteger(1, java.util.Arrays.copyOfRange(sig, 32, 64));
    byte[] highS = org.web3j.utils.Numeric.toBytesPadded(n.subtract(s), 32);
    System.arraycopy(highS, 0, sig, 32, 32);
    sig[64] = (byte) (sig[64] == 27 ? 28 : 27);
    assertThatThrownBy(() -> Signatures.recoverAddress(digest, org.web3j.utils.Numeric.toHexString(sig)))
        .hasMessageContaining("high s");
  }
}
