package com.sample.tokenizedcash.chain.besu;

import static org.assertj.core.api.Assertions.assertThat;

import com.sample.tokenizedcash.TestProps;
import com.sample.tokenizedcash.chain.ChainDomains;
import com.sample.tokenizedcash.domain.ChainKind;
import com.sample.tokenizedcash.domain.InstructionRecord;
import com.sample.tokenizedcash.domain.Intent;
import com.sample.tokenizedcash.service.InstructionFactory;
import com.sample.tokenizedcash.service.NewInstruction;
import com.sample.tokenizedcash.signer.LocalKeySigner;
import java.io.InputStream;
import java.math.BigInteger;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class BesuAdapterTest {
  @Test
  void settleCalldataMatchesEthers() throws Exception {
    JsonNode v;
    try (InputStream in = getClass().getResourceAsStream("/parity/vectors.json")) {
      v = JsonMapper.builder().build().readTree(in);
    }
    InstructionFactory factory = new InstructionFactory(new ChainDomains(TestProps.props()), Clock.systemUTC());
    InstructionRecord signed = factory.buildSigned(new NewInstruction(ChainKind.BESU, Intent.MINT_ONLY, "CA",
        "0x00000000000000000000000000000000000000aa", null, "0x00000000000000000000000000000000000000bb",
        BigInteger.TEN.pow(20), "0x" + "12".repeat(32), "0x" + "34".repeat(32), "k", null, null, 1765000000L),
        new LocalKeySigner(v.at("/signature/privateKey").asString()));
    assertThat(signed.signature()).isEqualTo(v.at("/besuSettle/signature").asString());
    assertThat(BesuAdapter.encodeSettle(signed)).isEqualTo(v.at("/besuSettle/calldata").asString());
  }
}
