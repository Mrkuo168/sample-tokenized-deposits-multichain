package com.sample.tokenizedcash.chain.canton;

import static com.sample.tokenizedcash.TestProps.CA;
import static com.sample.tokenizedcash.TestProps.ISSUER;
import static com.sample.tokenizedcash.TestProps.MX;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sample.tokenizedcash.chain.SubmitResult;
import com.sample.tokenizedcash.domain.ChainKind;
import com.sample.tokenizedcash.domain.InstructionRecord;
import com.sample.tokenizedcash.domain.Intent;
import com.sample.tokenizedcash.domain.LifecycleStatus;
import java.math.BigInteger;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Ported from lib/chains/canton/adapter.test.ts, against a real HTTP fake of the JSON Ledger API. */
class CantonAdapterTest {
  static final String PKG = "deposit-token";
  FakeLedger ledger;
  CantonAdapter adapter;

  static String tid(String m, String e) {
    return "#" + PKG + ":DepositToken." + m + ":" + e;
  }

  @BeforeEach
  void setUp() throws Exception {
    ledger = new FakeLedger();
    ledger.contracts.addAll(List.of(
        new FakeLedger.Contract("cfg", tid("Core", "IssuerConfig"), Map.of("issuer", ISSUER, "symbol", "tCAD")),
        new FakeLedger.Contract("sup", tid("Core", "SupplyState"),
            Map.of("issuer", ISSUER, "symbol", "tCAD", "totalSupply", "150.0")),
        new FakeLedger.Contract("acc-ca", tid("Core", "Account"), Map.of("issuer", ISSUER, "owner", CA, "symbol", "tCAD")),
        new FakeLedger.Contract("acc-mx", tid("Core", "Account"), Map.of("issuer", ISSUER, "owner", MX, "symbol", "tCAD")),
        new FakeLedger.Contract("kyc-mx", tid("Compliance", "KycApproval"), Map.of("issuer", ISSUER, "subject", MX)),
        holding("h1", "40.0", CA),
        holding("h2", "100.0", CA),
        holding("h3-frozen", "500.0", ISSUER),
        holding("h4", "10.0", CA)));
    adapter = new CantonAdapter(ledger.client(null), PKG, ISSUER, "tCAD");
  }

  @AfterEach
  void tearDown() {
    ledger.close();
  }

  static FakeLedger.Contract holding(String cid, String amount, String locker) {
    return new FakeLedger.Contract(cid, tid("Core", "Holding"),
        Map.of("issuer", ISSUER, "owner", CA, "symbol", "tCAD", "amount", amount, "locker", locker));
  }

  static InstructionRecord instruction(int intent, String amount, String from, String to) {
    return new InstructionRecord("0x" + "11".repeat(32), LifecycleStatus.FUNDED, ChainKind.CANTON, "CA", intent, "0x0",
        new BigInteger(amount), "0x0", "0x0", 0, 0, 0, 0, "0x0", "0x0", null, null, null, null, "tCAD", from, to,
        null, null, null, null, "k", null, null, 0, 0);
  }

  @Test
  void mintMapsToAccountCreditAsIssuer() {
    SubmitResult res = adapter.submit(instruction(Intent.MINT_ONLY, "120000000000000000000", null, CA));
    assertThat(res).isEqualTo(new SubmitResult("upd-1", false));
    JsonNode cmd = ledger.submissions.get(0);
    assertThat(cmd.path("commandId").asString()).isEqualTo("0x" + "11".repeat(32));
    assertThat(cmd.path("actAs").get(0).asString()).isEqualTo(ISSUER);
    JsonNode ex = cmd.path("commands").get(0).path("ExerciseCommand");
    assertThat(ex.path("templateId").asString()).isEqualTo(tid("Core", "Account"));
    assertThat(ex.path("contractId").asString()).isEqualTo("acc-ca");
    assertThat(ex.path("choice").asString()).isEqualTo("Account_Credit");
    assertThat(ex.path("choiceArgument").path("amount").asString()).isEqualTo("120.0");
    assertThat(ex.path("choiceArgument").path("supplyCid").asString()).isEqualTo("sup");
    assertThat(ex.path("choiceArgument").path("configCid").asString()).isEqualTo("cfg");
  }

  @Test
  void transferIsAtomicAndSkipsFrozenHoldings() {
    adapter.submit(instruction(Intent.BURN_AND_MINT, "120000000000000000000", CA, MX));
    JsonNode cmd = ledger.submissions.get(0);
    assertThat(cmd.path("actAs").toString()).isEqualTo("[\"" + CA + "\",\"" + MX + "\"]");
    assertThat(cmd.path("readAs").toString()).isEqualTo("[\"" + ISSUER + "\"]");
    JsonNode ex = cmd.path("commands").get(0).path("ExerciseCommand");
    assertThat(ex.path("choice").asString()).isEqualTo("Account_TransferTo");
    assertThat(ex.path("contractId").asString()).isEqualTo("acc-ca");
    JsonNode arg = ex.path("choiceArgument");
    assertThat(arg.path("recipient").asString()).isEqualTo(MX);
    assertThat(arg.path("recipientAccountCid").asString()).isEqualTo("acc-mx");
    assertThat(arg.path("kycCid").asString()).isEqualTo("kyc-mx");
    assertThat(arg.path("holdingCids").toString()).isEqualTo("[\"h2\",\"h1\"]"); // largest first: 100 + 40 >= 120
  }

  @Test
  void burnMapsToAccountDebitAsOwner() {
    adapter.submit(instruction(Intent.BURN_ONLY, "5000000000000000000", CA, null));
    JsonNode cmd = ledger.submissions.get(0);
    assertThat(cmd.path("actAs").toString()).isEqualTo("[\"" + CA + "\"]");
    assertThat(cmd.path("readAs").toString()).isEqualTo("[\"" + ISSUER + "\"]");
    JsonNode ex = cmd.path("commands").get(0).path("ExerciseCommand");
    assertThat(ex.path("choice").asString()).isEqualTo("Account_Debit");
    assertThat(ex.path("choiceArgument").path("holdingCids").toString()).isEqualTo("[\"h2\"]");
  }

  @Test
  void failsOnInsufficientUnlockedBalance() {
    assertThatThrownBy(() -> adapter.submit(instruction(Intent.BURN_ONLY, "200000000000000000000", CA, null)))
        .hasMessageContaining("Insufficient unlocked balance");
  }

  @Test
  void existingReceiptMeansAlreadyExecuted() {
    ledger.contracts.add(new FakeLedger.Contract("rcpt", tid("Compliance", "SettlementReceipt"),
        Map.of("issuer", ISSUER, "instructionId", "0x" + "11".repeat(32))));
    SubmitResult res = adapter.submit(instruction(Intent.MINT_ONLY, "120000000000000000000", null, CA));
    assertThat(res).isEqualTo(new SubmitResult("rcpt", true));
    assertThat(ledger.submissions).isEmpty();
    assertThat(adapter.isExecuted("0x" + "11".repeat(32))).isTrue();
    assertThat(adapter.isExecuted("0x" + "22".repeat(32))).isFalse();
  }

  @Test
  void readsBalancesAndSupplyIn18DecimalUnits() {
    assertThat(adapter.balanceOf(CA).balanceRaw()).isEqualTo("650000000000000000000"); // includes the frozen holding
    assertThat(adapter.tokenInfo().totalSupplyRaw()).isEqualTo("150000000000000000000");
    assertThat(adapter.height()).isEqualTo("42");
  }
}
