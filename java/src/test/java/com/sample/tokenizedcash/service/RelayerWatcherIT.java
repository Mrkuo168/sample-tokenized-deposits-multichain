package com.sample.tokenizedcash.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.sample.tokenizedcash.IntegrationTestBase;
import com.sample.tokenizedcash.TestProps;
import com.sample.tokenizedcash.chain.ChainAdapter;
import com.sample.tokenizedcash.chain.ChainAdapters;
import com.sample.tokenizedcash.chain.SubmitResult;
import com.sample.tokenizedcash.domain.ChainKind;
import com.sample.tokenizedcash.domain.LifecycleStatus;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** Ported from lambdas/relayer/handler.test.ts, plus the BL-10 confirmation timeout. */
class RelayerWatcherIT extends IntegrationTestBase {
  @MockitoBean ChainAdapters mockAdapters;
  @Autowired IntakeService intake;
  @Autowired JdbcClient jdbc;
  ChainAdapter adapter;

  @BeforeEach
  void wire() {
    adapter = mock(ChainAdapter.class);
    when(adapter.chain()).thenReturn(ChainKind.CANTON);
    when(mockAdapters.has(ChainKind.CANTON)).thenReturn(true);
    when(mockAdapters.get(ChainKind.CANTON)).thenReturn(adapter);
  }

  String cantonMint() {
    return (String) intake.mint(new IntakeService.MintRequest("CANTON", null, "1000000000000000000", TestProps.CA,
        "REF-" + UUID.randomUUID(), null, null, null), null).body().get("instructionId");
  }

  @Test
  void recordsSubmittedWithLedgerReference() {
    String id = cantonMint();
    when(adapter.submit(any())).thenReturn(new SubmitResult("upd-1", false));
    relayer.relay(ChainKind.CANTON);
    assertThat(instruction(id).status()).isEqualTo(LifecycleStatus.SUBMITTED);
    assertThat(instruction(id).chainRef()).isEqualTo("upd-1");
    assertThat(instruction(id).txHash()).isEqualTo("upd-1");
  }

  @Test
  void doesNotMarkFailedWhenLedgerSettledDespiteError() {
    String id = cantonMint();
    when(adapter.submit(any())).thenThrow(new IllegalStateException("The operation was aborted due to timeout"));
    when(adapter.isExecuted(anyString())).thenReturn(true);
    relayer.relay(ChainKind.CANTON);
    assertThat(instruction(id).status()).isEqualTo(LifecycleStatus.SUBMITTED);
  }

  @Test
  void marksFailedWhenLedgerHasNotSettled() {
    String id = cantonMint();
    when(adapter.submit(any())).thenThrow(new IllegalStateException("Insufficient unlocked balance"));
    when(adapter.isExecuted(anyString())).thenReturn(false);
    relayer.relay(ChainKind.CANTON);
    assertThat(instruction(id).status()).isEqualTo(LifecycleStatus.FAILED);
    assertThat(instruction(id).failureReason()).contains("Insufficient unlocked balance");
  }

  @Test
  void refusesCantonInstructionWhoseSignatureDoesNotVerify() {
    String id = cantonMint();
    jdbc.sql("UPDATE instruction SET amount = amount * 2 WHERE instruction_id = :id").param("id", id).update();
    when(adapter.isExecuted(anyString())).thenReturn(false);
    relayer.relay(ChainKind.CANTON);
    verify(adapter, never()).submit(argThat(i -> i.instructionId().equals(id)));
    assertThat(instruction(id).status()).isEqualTo(LifecycleStatus.FAILED);
    assertThat(instruction(id).failureReason()).contains("instructionId does not match");
  }

  @Test
  void watcherFailsInstructionsNotConfirmedWithinTimeout() {
    String id = cantonMint();
    when(adapter.submit(any())).thenReturn(new SubmitResult("upd-2", false));
    when(adapter.isExecuted(anyString())).thenReturn(false);
    relayer.relay(ChainKind.CANTON);
    watcher.watch(ChainKind.CANTON);
    assertThat(instruction(id).status()).isEqualTo(LifecycleStatus.SUBMITTED);

    jdbc.sql("UPDATE instruction SET submitted_at = submitted_at - 3600000 WHERE instruction_id = :id")
        .param("id", id).update();
    watcher.watch(ChainKind.CANTON);
    assertThat(instruction(id).status()).isEqualTo(LifecycleStatus.FAILED);
    assertThat(instruction(id).failureReason()).startsWith("CONFIRMATION_TIMEOUT");
  }

  @Test
  void ignoresOtherChains() {
    cantonMint();
    when(mockAdapters.has(ChainKind.BESU)).thenReturn(false);
    assertThat(relayer.relay(ChainKind.BESU)).isZero();
    verify(adapter, never()).submit(any());
  }
}
