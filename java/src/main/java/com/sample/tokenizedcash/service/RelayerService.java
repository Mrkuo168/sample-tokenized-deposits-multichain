package com.sample.tokenizedcash.service;

import com.sample.tokenizedcash.audit.AuditTrail;
import com.sample.tokenizedcash.chain.ChainAdapter;
import com.sample.tokenizedcash.chain.ChainAdapters;
import com.sample.tokenizedcash.chain.SubmitResult;
import com.sample.tokenizedcash.chain.canton.CantonVerifier;
import com.sample.tokenizedcash.config.PlatformProperties;
import com.sample.tokenizedcash.domain.ChainKind;
import com.sample.tokenizedcash.domain.InstructionRecord;
import com.sample.tokenizedcash.domain.LifecycleStatus;
import com.sample.tokenizedcash.store.InstructionStore;
import java.time.Clock;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Submits FUNDED instructions to their ledger (TS: lambdas/relayer/handler.ts).
 * Replaces the DynamoDB-stream trigger with a lease-based poll, so several
 * replicas can run without double submission; adapters are idempotent on the
 * instructionId as a second guard.
 */
@Service
public class RelayerService {
  private static final Logger log = LoggerFactory.getLogger(RelayerService.class);

  private final InstructionStore store;
  private final AuditTrail audit;
  private final ChainAdapters adapters;
  private final ObjectProvider<CantonVerifier> cantonVerifier;
  private final TransactionTemplate tx;
  private final PlatformProperties.Workers cfg;
  private final Clock clock;

  public RelayerService(InstructionStore store, AuditTrail audit, ChainAdapters adapters,
      ObjectProvider<CantonVerifier> cantonVerifier, TransactionTemplate tx, PlatformProperties props, Clock clock) {
    this.store = store;
    this.audit = audit;
    this.adapters = adapters;
    this.cantonVerifier = cantonVerifier;
    this.tx = tx;
    this.cfg = props.workers();
    this.clock = clock;
  }

  /** One relayer tick for a chain. Returns the number of instructions handled. */
  public int relay(ChainKind chain) {
    if (!adapters.has(chain)) {
      return 0;
    }
    int handled = 0;
    long now = clock.millis();
    for (String id : store.findWork(LifecycleStatus.FUNDED, chain, now, cfg.batchSize())) {
      if (store.claim(id, LifecycleStatus.FUNDED, now, now + cfg.lease().toMillis())) {
        store.findInstruction(id).ifPresent(this::process);
        handled++;
      }
    }
    return handled;
  }

  void process(InstructionRecord instruction) {
    String id = instruction.instructionId();
    ChainKind chain = instruction.chain();
    ChainAdapter adapter = adapters.get(chain);
    try {
      // Besu verifies the CSI signature on-chain; Canton does not, so check it here.
      if (chain == ChainKind.CANTON) {
        cantonVerifier.getObject().verify(instruction);
      }
      SubmitResult result = adapter.submit(instruction);
      record(id, LifecycleStatus.SUBMITTED, result.chainRef(), result.chainRef(), null,
          result.alreadyExecuted() ? "Already settled on " + chain + "; retry recorded as submitted"
              : "Submitted to " + chain);
      log.info("Relayer({}): {} submitted, ref={}", chain, id, result.chainRef());
    } catch (RuntimeException e) {
      String message = String.valueOf(e.getMessage());
      log.error("Relayer({}) error for {}: {}", chain, id, message);
      // A timeout can surface after the ledger committed: never mark a settled instruction FAILED.
      if (settledDespiteError(adapter, id)) {
        record(id, LifecycleStatus.SUBMITTED, "confirmed-after-error", null, null,
            "Submission to " + chain + " reported an error but the ledger shows it settled: " + cut(message, 200));
        return;
      }
      record(id, LifecycleStatus.FAILED, null, null, cut(message, 500),
          "Relayer submission to " + chain + " failed: " + cut(message, 200));
    }
  }

  private void record(String id, LifecycleStatus to, String chainRef, String txHash, String failure, String detail) {
    tx.executeWithoutResult(status -> {
      Optional<InstructionRecord> before = store.findInstructionForUpdate(id);
      if (before.isEmpty() || before.get().status() != LifecycleStatus.FUNDED) {
        log.warn("Relayer: {} is no longer FUNDED; not recording {}", id, to);
        return;
      }
      long now = clock.millis();
      store.transition(id, LifecycleStatus.FUNDED, to, chainRef, txHash, failure, now);
      InstructionRecord b = before.get();
      audit.append(id, to.name(), to, detail, to == LifecycleStatus.SUBMITTED ? chainRef : null,
          new StateChange(b.status().name(), b.chainRef(), b.txHash(), b.failureReason()),
          new StateChange(to.name(), chainRef != null ? chainRef : b.chainRef(), txHash != null ? txHash : b.txHash(),
              failure != null ? failure : b.failureReason()));
    });
  }

  private static boolean settledDespiteError(ChainAdapter adapter, String id) {
    try {
      return adapter.isExecuted(id);
    } catch (RuntimeException check) {
      log.error("Relayer: could not check {} after error: {}", id, check.getMessage());
      return false;
    }
  }

  static String cut(String s, int max) {
    return s == null || s.length() <= max ? s : s.substring(0, max);
  }
}
