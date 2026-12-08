package com.sample.tokenizedcash.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.sample.tokenizedcash.IntegrationTestBase;
import com.sample.tokenizedcash.TestProps;
import com.sample.tokenizedcash.domain.InstructionRecord;
import com.sample.tokenizedcash.domain.LifecycleStatus;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** Ported from lambdas/stage-handlers/handler.test.ts: a repeated MINTED confirmation creates one transfer. */
class StageHandlerIT extends IntegrationTestBase {
  @Autowired IntakeService intake;
  @Autowired StageHandler stages;
  @Autowired TransactionTemplate tx;

  long transfersFor(String mintId) {
    return store.listInstructions(null, 500).stream()
        .filter(i -> ("transfer from mint " + mintId).equals(i.reference()))
        .count();
  }

  void confirmTwice(InstructionRecord mint) {
    tx.executeWithoutResult(s -> stages.onConfirmed(mint, LifecycleStatus.MINTED));
    tx.executeWithoutResult(s -> stages.onConfirmed(mint, LifecycleStatus.MINTED));
  }

  @Test
  void createsExactlyOneBesuTransfer() {
    String id = (String) intake.mint(new IntakeService.MintRequest(null, "0x00000000000000000000000000000000000000aa",
        "100000000000000000000", "0x00000000000000000000000000000000000000ca", "R-" + UUID.randomUUID(), null, null,
        null), null).body().get("instructionId");
    confirmTwice(instruction(id));
    assertThat(transfersFor(id)).isEqualTo(1);
  }

  @Test
  void createsExactlyOneCantonTransferToMx() {
    String id = (String) intake.mint(new IntakeService.MintRequest("CANTON", null, "100000000000000000000",
        TestProps.CA, "R-" + UUID.randomUUID(), null, null, null), null).body().get("instructionId");
    confirmTwice(instruction(id));
    InstructionRecord t = store.listInstructions(null, 500).stream()
        .filter(i -> ("transfer from mint " + id).equals(i.reference())).findFirst().orElseThrow();
    assertThat(transfersFor(id)).isEqualTo(1);
    assertThat(t.cantonFromParty()).isEqualTo(TestProps.CA);
    assertThat(t.cantonToParty()).isEqualTo(TestProps.MX);
    assertThat(t.cantonAsset()).isEqualTo("tCAD");
  }
}
