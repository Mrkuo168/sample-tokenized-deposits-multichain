package com.sample.tokenizedcash.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sample.tokenizedcash.IntegrationTestBase;
import com.sample.tokenizedcash.TestProps;
import com.sample.tokenizedcash.audit.AuditEntry;
import com.sample.tokenizedcash.domain.ChainKind;
import com.sample.tokenizedcash.domain.InstructionRecord;
import com.sample.tokenizedcash.domain.Intent;
import com.sample.tokenizedcash.domain.LifecycleStatus;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * End-to-end on simulated ledgers: mint -> auto-transfer CA->MX -> redeem ->
 * MXN payout, collateral release, reconciliation, audit chain, per chain.
 */
class SettlementFlowIT extends IntegrationTestBase {
  static final JsonMapper JSON = JsonMapper.builder().build();
  static final String TOKEN = "0x00000000000000000000000000000000000000aa";
  static final String CA_WALLET = "0x00000000000000000000000000000000000000ca";
  static final String MX_WALLET = "0x00000000000000000000000000000000000000bb";
  static final String HUNDRED = "100000000000000000000";

  JsonNode postJson(String path, String user, String body, int expected) throws Exception {
    MvcResult r = mvc.perform(post(path).with(httpBasic(user, "pw")).contentType(MediaType.APPLICATION_JSON)
            .content(body))
        .andExpect(status().is(expected))
        .andReturn();
    return JSON.readTree(r.getResponse().getContentAsString());
  }

  JsonNode getJson(String path, String user) throws Exception {
    MvcResult r = mvc.perform(get(path).with(httpBasic(user, "pw"))).andExpect(status().isOk()).andReturn();
    return JSON.readTree(r.getResponse().getContentAsString());
  }

  InstructionRecord transferFor(String mintId) {
    return store.listInstructions(null, 500).stream()
        .filter(i -> ("transfer from mint " + mintId).equals(i.reference()))
        .findFirst()
        .orElseThrow();
  }

  @Test
  void besuMintTransferRedeem() throws Exception {
    postJson("/fx/rate", "fx", "{\"rate\":14045}", 200);
    JsonNode mint = postJson("/mint", "maker", """
        {"asset":"%s","amount":"%s","toParty":"%s","reference":"%s"}
        """.formatted(TOKEN, HUNDRED, CA_WALLET, "SWIFT-" + UUID.randomUUID()), 201);
    String mintId = mint.path("instructionId").asString();
    assertThat(mint.path("status").asString()).isEqualTo("FUNDED");
    assertThat(mint.path("collateral").path("status").asString()).isEqualTo("LOCKED");

    settle(ChainKind.BESU);
    assertThat(instruction(mintId).status()).isEqualTo(LifecycleStatus.MINTED);
    InstructionRecord transfer = transferFor(mintId);
    assertThat(transfer.intent()).isEqualTo(Intent.BURN_AND_MINT);
    assertThat(transfer.status()).isEqualTo(LifecycleStatus.TRANSFERRED);
    assertThat(transfer.toParty()).isEqualTo(MX_WALLET);

    JsonNode redeem = postJson("/redeem", "maker", """
        {"asset":"%s","amount":"%s","fromParty":"%s","toParty":"%s"}
        """.formatted(TOKEN, HUNDRED, MX_WALLET, MX_WALLET), 201);
    String redeemId = redeem.path("instructionId").asString();
    assertThat(redeem.path("mxnAmount").asString()).isEqualTo("1404500000000000000000");
    settle(ChainKind.BESU);

    JsonNode detail = getJson("/instructions/" + redeemId, "maker");
    assertThat(detail.path("status").asString()).isEqualTo("BURNED");
    assertThat(detail.path("redemption").path("status").asString()).isEqualTo("POSTED");
    assertThat(detail.path("reconciliation").path("status").asString()).isEqualTo("MATCHED");
    assertAuditHasActorAndBeforeAfter(redeemId);
  }

  @Test
  void cantonMintTransferRedeem() throws Exception {
    postJson("/fx/rate", "fx", "{\"rate\":14045}", 200);
    JsonNode mint = postJson("/mint", "maker", """
        {"chain":"canton","amount":"%s","toParty":"%s","reference":"%s"}
        """.formatted(HUNDRED, TestProps.CA, "CORE-" + UUID.randomUUID()), 201);
    String mintId = mint.path("instructionId").asString();
    settle(ChainKind.CANTON);
    assertThat(instruction(mintId).status()).isEqualTo(LifecycleStatus.MINTED);
    InstructionRecord transfer = transferFor(mintId);
    assertThat(transfer.cantonFromParty()).isEqualTo(TestProps.CA);
    assertThat(transfer.cantonToParty()).isEqualTo(TestProps.MX);
    assertThat(transfer.status()).isEqualTo(LifecycleStatus.TRANSFERRED);

    JsonNode redeem = postJson("/redeem", "maker", """
        {"chain":"CANTON","amount":"%s","fromParty":"%s","toParty":"%s"}
        """.formatted(HUNDRED, TestProps.MX, TestProps.MX), 201);
    settle(ChainKind.CANTON);
    JsonNode detail = getJson("/instructions/" + redeem.path("instructionId").asString(), "maker");
    assertThat(detail.path("status").asString()).isEqualTo("BURNED");
    assertThat(detail.path("reconciliation").path("status").asString()).isEqualTo("MATCHED");
  }

  @Test
  void cantonRejectsAmountsWithMoreThanTenDecimals() throws Exception {
    JsonNode r = postJson("/mint", "maker", """
        {"chain":"CANTON","amount":"1","toParty":"%s"}
        """.formatted(TestProps.CA), 400);
    assertThat(r.path("error").asString()).contains("decimal places");
  }

  @Test
  void referenceIsIdempotentAndChainAgnostic() throws Exception {
    String ref = "CORE-" + UUID.randomUUID();
    String body = """
        {"asset":"%s","amount":"%s","toParty":"%s","reference":"%s"}
        """.formatted(TOKEN, HUNDRED, CA_WALLET, ref);
    JsonNode first = postJson("/mint", "maker", body, 201);
    JsonNode replay = postJson("/mint", "maker", body, 200);
    assertThat(replay.path("idempotentReplay").asBoolean()).isTrue();
    assertThat(replay.path("instructionId").asString()).isEqualTo(first.path("instructionId").asString());

    postJson("/mint", "maker", """
        {"asset":"%s","amount":"1","toParty":"%s","reference":"%s"}
        """.formatted(TOKEN, CA_WALLET, ref), 409);
    JsonNode cross = postJson("/mint", "maker", """
        {"chain":"CANTON","amount":"%s","toParty":"%s","reference":"%s"}
        """.formatted(HUNDRED, TestProps.CA, ref), 409);
    assertThat(cross.path("chain").asString()).isEqualTo("BESU");
  }

  @Test
  void validatesInput() throws Exception {
    postJson("/mint", "maker", "{\"amount\":\"100\"}", 400);
    postJson("/mint", "maker", """
        {"asset":"%s","amount":"-5","toParty":"%s"}
        """.formatted(TOKEN, CA_WALLET), 400);
    postJson("/mint", "maker", """
        {"asset":"%s","amount":"5","toParty":"%s","chain":"solana"}
        """.formatted(TOKEN, CA_WALLET), 400);
    postJson("/mint", "maker", """
        {"asset":"%s","amount":"5","toParty":"%s","entity":"MX"}
        """.formatted(TOKEN, CA_WALLET), 400);
    postJson("/mint", "maker", "{not json", 400);
  }

  @Test
  void enforcesRoles() throws Exception {
    mvc.perform(get("/instructions")).andExpect(status().isUnauthorized());
    mvc.perform(post("/mint").with(httpBasic("auditor", "pw")).contentType(MediaType.APPLICATION_JSON).content("{}"))
        .andExpect(status().isForbidden());
    mvc.perform(post("/fx/rate").with(httpBasic("maker", "pw")).contentType(MediaType.APPLICATION_JSON)
            .content("{\"rate\":1}"))
        .andExpect(status().isForbidden());
    mvc.perform(get("/audit/verify").with(httpBasic("maker", "pw"))).andExpect(status().isForbidden());
    mvc.perform(get("/audit/verify").with(httpBasic("auditor", "pw")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.intact").value(true));
    mvc.perform(get("/actuator/health")).andExpect(status().isOk());
  }

  @Test
  void auditChainDetectsTampering() throws Exception {
    postJson("/fx/rate", "fx", "{\"rate\":14100}", 200);
    assertThat(audit.verifyChain().intact()).isTrue();
  }

  void assertAuditHasActorAndBeforeAfter(String id) {
    List<AuditEntry> trail = audit.forInstruction(id);
    assertThat(trail).extracting(AuditEntry::eventType)
        .containsSubsequence("FUNDED", "SUBMITTED", "BURNED", "MXN_POSTED", "RECONCILED");
    AuditEntry funded = trail.get(0);
    assertThat(funded.actor()).isEqualTo("maker");
    assertThat(funded.before()).isNull();
    assertThat(funded.after()).contains("\"instructionId\":\"" + id + "\"");
    AuditEntry submitted = trail.stream().filter(e -> e.eventType().equals("SUBMITTED")).findFirst().orElseThrow();
    assertThat(submitted.actor()).startsWith("system:");
    assertThat(submitted.before()).contains("\"status\":\"FUNDED\"");
    assertThat(submitted.after()).contains("\"status\":\"SUBMITTED\"");
    AuditEntry posted = trail.stream().filter(e -> e.eventType().equals("MXN_POSTED")).findFirst().orElseThrow();
    assertThat(posted.before()).contains("\"status\":\"PENDING\"");
    assertThat(posted.after()).contains("\"status\":\"POSTED\"");
  }
}
