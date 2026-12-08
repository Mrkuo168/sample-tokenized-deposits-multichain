package com.sample.tokenizedcash.csi;

import static org.assertj.core.api.Assertions.assertThat;

import com.sample.tokenizedcash.chain.canton.CantonIdentity;
import com.sample.tokenizedcash.signer.LocalKeySigner;
import java.io.InputStream;
import java.math.BigInteger;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Byte-for-byte parity with the TypeScript implementation. Vectors come from
 * java/parity/gen-vectors.ts, which runs the TS code itself.
 */
class ParityVectorsTest {
  static JsonNode v;

  @BeforeAll
  static void load() throws Exception {
    try (InputStream in = ParityVectorsTest.class.getResourceAsStream("/parity/vectors.json")) {
      v = JsonMapper.builder().build().readTree(in);
    }
  }

  static String s(JsonNode n, String path) {
    return n.at(path).asString();
  }

  static CsiFields params() {
    JsonNode p = v.at("/csi/params");
    return new CsiFields(s(p, "/messageDigest"), s(p, "/asset"), new BigInteger(s(p, "/amount")), s(p, "/fromParty"),
        s(p, "/toParty"), p.at("/valueTime").asLong(), p.at("/createdAt").asLong(), p.at("/expiry").asLong(),
        p.at("/intent").asInt(), p.at("/chainId").asLong(), s(p, "/nonce"));
  }

  @Test
  void messageDigestIsKeccakOfUtf8() {
    assertThat(CsiCodec.keccakUtf8("test-payment-001")).isEqualTo(s(v, "/csi/params/messageDigest"));
  }

  @Test
  void instructionIdMatches() {
    assertThat(CsiCodec.deriveInstructionId(params())).isEqualTo(s(v, "/csi/instructionId"));
  }

  @Test
  void eip712DigestMatches() {
    assertThat(CsiCodec.hashTypedData(CsiCodec.build(params()), "0xcccccccccccccccccccccccccccccccccccccccc"))
        .isEqualTo(s(v, "/csi/typedDataHash"));
  }

  @Test
  void idempotencyKeysMatch() {
    CsiFields p = params();
    assertThat(CsiCodec.idempotencyKey(p.asset(), p.amount(), p.fromParty(), p.toParty(), p.intent(), p.chainId(),
        "ref-123")).isEqualTo(s(v, "/csi/idempotencyKeyRef123"));
    assertThat(CsiCodec.idempotencyKey(p.asset(), p.amount(), p.fromParty(), p.toParty(), p.intent(), p.chainId(),
        "")).isEqualTo(s(v, "/csi/idempotencyKeyEmpty"));
    assertThat(CsiCodec.clientIdempotencyKey("req-abc")).isEqualTo(s(v, "/csi/clientIdempotencyKey"));
    assertThat(CsiCodec.referenceIdempotencyKey(0, "CORE-REF-1")).isEqualTo(s(v, "/csi/referenceIdempotencyKey"));
  }

  @Test
  void cantonIdentityMatches() {
    assertThat(CantonIdentity.partyAddress(s(v, "/canton/ca"))).isEqualTo(s(v, "/canton/partyAddressCa"));
    assertThat(CantonIdentity.instrumentAddress(s(v, "/canton/issuer"), "tCAD"))
        .isEqualTo(s(v, "/canton/instrumentAddress"));
    assertThat(CantonIdentity.verifyingContract(s(v, "/canton/issuer"))).isEqualTo(s(v, "/canton/verifyingContract"));
    for (JsonNode pair : v.at("/canton/damlDecimals")) {
      assertThat(CantonIdentity.toDamlDecimal(new BigInteger(pair.get(0).asString()))).isEqualTo(pair.get(1).asString());
      assertThat(CantonIdentity.fromDamlDecimal(pair.get(1).asString()).toString()).isEqualTo(pair.get(0).asString());
    }
  }

  @Test
  void signatureMatchesEthersAndRecovers() {
    LocalKeySigner signer = new LocalKeySigner(s(v, "/signature/privateKey"));
    assertThat(signer.address()).isEqualTo(s(v, "/signature/address"));
    String sig = signer.signDigest(s(v, "/signature/digest"));
    assertThat(sig).isEqualTo(s(v, "/signature/signature"));
    assertThat(Signatures.recoverAddress(s(v, "/signature/digest"), sig)).isEqualTo(signer.address());
  }
}
