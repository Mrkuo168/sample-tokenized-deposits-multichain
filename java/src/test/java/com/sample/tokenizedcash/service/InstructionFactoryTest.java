package com.sample.tokenizedcash.service;

import static com.sample.tokenizedcash.TestProps.CA;
import static org.assertj.core.api.Assertions.assertThat;

import com.sample.tokenizedcash.TestProps;
import com.sample.tokenizedcash.chain.ChainDomains;
import com.sample.tokenizedcash.csi.CsiCodec;
import com.sample.tokenizedcash.csi.CsiFields;
import com.sample.tokenizedcash.csi.Signatures;
import com.sample.tokenizedcash.domain.ChainKind;
import com.sample.tokenizedcash.domain.Constants;
import com.sample.tokenizedcash.domain.InstructionRecord;
import com.sample.tokenizedcash.domain.Intent;
import com.sample.tokenizedcash.signer.LocalKeySigner;
import java.io.InputStream;
import java.math.BigInteger;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Ported from lib/instruction.test.ts, plus parity with prepared records from the TS code. */
class InstructionFactoryTest {
  final InstructionFactory factory = new InstructionFactory(new ChainDomains(TestProps.props()), Clock.systemUTC());

  NewInstruction base(ChainKind chain, int intent, String asset, String from, String to, Long createdAt) {
    return new NewInstruction(chain, intent, "CA", asset, from, to, BigInteger.TEN.pow(20), "0x" + "12".repeat(32),
        "0x" + "34".repeat(32), "k", null, null, createdAt);
  }

  @Test
  void buildsCantonCsiWhoseIdMatchesTheDerivation() {
    InstructionRecord r = factory.prepare(base(ChainKind.CANTON, Intent.MINT_ONLY, null, null, CA, null)).record();
    assertThat(r.chain()).isEqualTo(ChainKind.CANTON);
    assertThat(r.chainId()).isEqualTo(Constants.CANTON_CHAIN_ID);
    assertThat(r.cantonToParty()).isEqualTo(CA);
    assertThat(r.cantonAsset()).isEqualTo("tCAD");
    assertThat(r.instructionId()).isEqualTo(CsiCodec.deriveInstructionId(new CsiFields(r.messageDigest(), r.asset(),
        r.amount(), r.fromParty(), r.toParty(), r.valueTime(), r.createdAt(), r.expiry(), r.intent(), r.chainId(),
        r.nonce())));
  }

  @Test
  void signsTheSameEnvelopeOnBothChains() {
    LocalKeySigner signer = LocalKeySigner.random();
    InstructionFactory.Prepared canton = factory.prepare(base(ChainKind.CANTON, Intent.MINT_ONLY, null, null, CA, null));
    InstructionRecord signed = factory.sign(canton, signer);
    assertThat(signed.signer()).isEqualTo(signer.address());
    assertThat(Signatures.recoverAddress(canton.digest(), signed.signature())).isEqualTo(signer.address());

    InstructionFactory.Prepared besu = factory.prepare(base(ChainKind.BESU, Intent.MINT_ONLY,
        "0x00000000000000000000000000000000000000aa", null, "0x00000000000000000000000000000000000000bb", null));
    assertThat(besu.record().cantonToParty()).isNull();
    assertThat(besu.digest()).isNotEqualTo(canton.digest());
  }

  @Test
  void preparedRecordsMatchTypeScript() throws Exception {
    JsonNode v;
    try (InputStream in = getClass().getResourceAsStream("/parity/vectors.json")) {
      v = JsonMapper.builder().build().readTree(in);
    }
    InstructionFactory.Prepared canton = factory.prepare(base(ChainKind.CANTON, Intent.BURN_AND_MINT, null, CA,
        TestProps.MX, 1765000000L));
    assertThat(canton.record().instructionId()).isEqualTo(v.at("/prepared/canton/record/pk").asString());
    assertThat(canton.record().toParty()).isEqualTo(v.at("/prepared/canton/record/toParty").asString());
    assertThat(canton.digest()).isEqualTo(v.at("/prepared/canton/digest").asString());

    InstructionFactory.Prepared besu = factory.prepare(base(ChainKind.BESU, Intent.MINT_ONLY,
        "0x00000000000000000000000000000000000000aa", null, "0x00000000000000000000000000000000000000bb",
        1765000000L));
    assertThat(besu.record().instructionId()).isEqualTo(v.at("/prepared/besu/record/pk").asString());
    assertThat(besu.digest()).isEqualTo(v.at("/prepared/besu/digest").asString());
  }
}
