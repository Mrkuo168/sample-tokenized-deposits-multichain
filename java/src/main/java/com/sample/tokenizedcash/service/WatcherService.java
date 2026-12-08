package com.sample.tokenizedcash.service;

import com.sample.tokenizedcash.audit.AuditTrail;
import com.sample.tokenizedcash.chain.ChainAdapters;
import com.sample.tokenizedcash.config.PlatformProperties;
import com.sample.tokenizedcash.domain.ChainKind;
import com.sample.tokenizedcash.domain.InstructionRecord;
import com.sample.tokenizedcash.domain.LifecycleStatus;
import com.sample.tokenizedcash.store.InstructionStore;
import java.time.Clock;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Confirms SUBMITTED instructions on their ledger and advances the state
 * machine (TS: lambdas/watcher/handler.ts). The stage handler runs in the same
 * database transaction as the status change, so a confirmed step and its
 * follow-up (auto-transfer, payout, collateral release, reconciliation) commit
 * together; this replaces the EventBridge hop.
 *
 * <p>An instruction not confirmed within {@code confirmation-timeout} is marked
 * FAILED and alerted (backlog BL-10), instead of staying SUBMITTED forever.
 */
@Service
public class WatcherService {
  private static final Logger log = LoggerFactory.getLogger(WatcherService.class);

  private final InstructionStore store;
  private final AuditTrail audit;
  private final ChainAdapters adapters;
  private final StageHandler stages;
  private final TransactionTemplate tx;
  private final PlatformProperties.Workers cfg;
  private final Clock clock;

  public WatcherService(InstructionStore store, AuditTrail audit, ChainAdapters adapters, StageHandler stages,
      TransactionTemplate tx, PlatformProperties props, Clock clock) {
    this.store = store;
    this.audit = audit;
    this.adapters = adapters;
    this.stages = stages;
    this.tx = tx;
    this.cfg = props.workers();
    this.clock = clock;
  }

  public int watch(ChainKind chain) {
    if (!adapters.has(chain)) {
      return 0;
    }
    int handled = 0;
    long now = clock.millis();
    for (String id : store.findWork(LifecycleStatus.SUBMITTED, chain, now, cfg.batchSize())) {
      if (!store.claim(id, LifecycleStatus.SUBMITTED, now, now + cfg.lease().toMillis())) {
        continue;
      }
      handled++;
      boolean executed;
      try {
        executed = adapters.get(chain).isExecuted(id);
      } catch (RuntimeException e) {
        log.error("Watcher({}): poll error for {}: {}", chain, id, e.getMessage());
        store.releaseLease(id);
        continue;
      }
      if (executed) {
        confirm(id, chain);
      } else if (timedOut(id, now)) {
        fail(id, chain);
      } else {
        store.releaseLease(id);
      }
    }
    return handled;
  }

  private boolean timedOut(String id, long now) {
    return store.submittedAt(id).map(at -> now - at > cfg.confirmationTimeout().toMillis()).orElse(false);
  }

  private void confirm(String id, ChainKind chain) {
    tx.executeWithoutResult(status -> {
      Optional<InstructionRecord> current = store.findInstructionForUpdate(id);
      if (current.isEmpty() || current.get().status() != LifecycleStatus.SUBMITTED) {
        return;
      }
      InstructionRecord before = current.get();
      LifecycleStatus next = LifecycleStatus.confirmedStatusFor(before.intent());
      store.transition(id, LifecycleStatus.SUBMITTED, next, null, null, null, clock.millis());
      String ref = before.chainRef() != null ? before.chainRef() : before.txHash();
      audit.append(id, next.name(), next,
          chain == ChainKind.CANTON
              ? "Canton confirmed: SettlementReceipt for " + id + " is active"
              : "On-chain confirmed: executed(" + id + ") = true",
          ref,
          new StateChange(before.status().name(), before.chainRef(), before.txHash(), before.failureReason()),
          new StateChange(next.name(), before.chainRef(), before.txHash(), before.failureReason()));
      stages.onConfirmed(before, next);
      log.info("Watcher({}): {} -> {}", chain, id, next);
    });
  }

  private void fail(String id, ChainKind chain) {
    tx.executeWithoutResult(status -> {
      Optional<InstructionRecord> current = store.findInstructionForUpdate(id);
      if (current.isEmpty() || current.get().status() != LifecycleStatus.SUBMITTED) {
        return;
      }
      InstructionRecord before = current.get();
      String reason = "CONFIRMATION_TIMEOUT: not confirmed on " + chain + " within " + cfg.confirmationTimeout();
      store.transition(id, LifecycleStatus.SUBMITTED, LifecycleStatus.FAILED, null, null, reason, clock.millis());
      audit.append(id, "FAILED", LifecycleStatus.FAILED, reason + ". Operator review required before any retry.",
          before.chainRef(),
          new StateChange(before.status().name(), before.chainRef(), before.txHash(), before.failureReason()),
          new StateChange(LifecycleStatus.FAILED.name(), before.chainRef(), before.txHash(), reason));
      log.error("ALERT Watcher({}): {} not confirmed within {}; marked FAILED", chain, id, cfg.confirmationTimeout());
    });
  }
}
