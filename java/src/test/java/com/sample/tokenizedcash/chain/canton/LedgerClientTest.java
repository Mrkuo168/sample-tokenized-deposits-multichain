package com.sample.tokenizedcash.chain.canton;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

/** Ported from lib/chains/canton/ledgerClient.test.ts. */
class LedgerClientTest {
  @Test
  void allowsHttpsAnywhereAndHttpOnlyOnLoopback() {
    assertThat(LedgerClient.isSafeForToken("https://participant.bank.internal:7575")).isTrue();
    assertThat(LedgerClient.isSafeForToken("http://localhost:7575")).isTrue();
    assertThat(LedgerClient.isSafeForToken("http://127.0.0.1:7575")).isTrue();
    assertThat(LedgerClient.isSafeForToken("http://participant.bank.internal:7575")).isFalse();
  }

  @Test
  void neverSendsTheTokenOverPlainHttpToARemoteHost() {
    LedgerClient client = new LedgerClient(RestClient.builder().build(), "http://participant.bank.internal:7575",
        "relayer", () -> "secret-jwt", null);
    assertThatThrownBy(client::ledgerEnd).hasMessageContaining("Refusing to send the Ledger API token");
  }

  @Test
  void sendsBearerTokenToLoopback() throws Exception {
    try (FakeLedger ledger = new FakeLedger()) {
      assertThat(ledger.client("local-jwt").ledgerEnd()).isEqualTo(42);
      assertThat(ledger.authHeaders).containsExactly("Bearer local-jwt");
    }
  }
}
