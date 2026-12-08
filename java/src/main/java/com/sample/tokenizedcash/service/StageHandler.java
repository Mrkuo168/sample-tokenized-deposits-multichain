package com.sample.tokenizedcash.service;

import com.sample.tokenizedcash.audit.AuditTrail;
import com.sample.tokenizedcash.config.PlatformProperties;
import com.sample.tokenizedcash.csi.CsiCodec;
import com.sample.tokenizedcash.domain.Amounts;
import com.sample.tokenizedcash.domain.ChainKind;
import com.sample.tokenizedcash.domain.CollateralLock;
import com.sample.tokenizedcash.domain.CollateralStatus;
import com.sample.tokenizedcash.domain.Entity;
import com.sample.tokenizedcash.domain.InstructionRecord;
import com.sample.tokenizedcash.domain.Intent;
import com.sample.tokenizedcash.domain.LifecycleStatus;
import com.sample.tokenizedcash.domain.PostingStatus;
import com.sample.tokenizedcash.domain.Reconciliation;
import com.sample.tokenizedcash.domain.ReconciliationStatus;
import com.sample.tokenizedcash.domain.RedemptionPosting;
import com.sample.tokenizedcash.signer.Signers;
import com.sample.tokenizedcash.store.InstructionStore;
import java.math.BigInteger;
import java.time.Clock;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Follow-up steps once a ledger confirms an instruction (TS:
 * lambdas/stage-handlers/handler.ts): MINTED creates the CA->MX transfer,
 * TRANSFERRED records the funded MX wallet, BURNED posts the MXN payout,
 * releases collateral FIFO and reconciles. Runs inside the watcher's
 * transaction and is idempotent if a confirmation is processed twice.
 */
@Service
public class StageHandler {
  private static final Logger log = LoggerFactory.getLogger(StageHandler.class);
  static final String TRANSFER_REFERENCE_PREFIX = "transfer from mint ";

  private final InstructionFactory factory;
  private final InstructionStore store;
  private final AuditTrail audit;
  private final Signers signers;
  private final PlatformProperties props;
  private final Clock clock;

  public StageHandler(InstructionFactory factory, InstructionStore store, AuditTrail audit, Signers signers,
      PlatformProperties props, Clock clock) {
    this.factory = factory;
    this.store = store;
    this.audit = audit;
    this.signers = signers;
    this.props = props;
    this.clock = clock;
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public void onConfirmed(InstructionRecord instr, LifecycleStatus status) {
    switch (status) {
      case MINTED -> handleMinted(instr);
      case TRANSFERRED -> handleTransferred(instr);
      case BURNED -> handleBurned(instr);
      default -> log.debug("Stage handler: no action for status={}", status);
    }
  }

  /** After a CA mint: initiate BURN_AND_MINT (CA -> MX) on the same chain. */
  void handleMinted(InstructionRecord mint) {
    if (!Entity.CA.equals(mint.entity())) {
      return;
    }
    ChainKind chain = mint.chain();
    if (chain == ChainKind.CANTON && blank(mint.cantonToParty())) {
      throw new IllegalStateException("Canton mint " + mint.instructionId() + " has no cantonToParty");
    }
    String mxParty = chain == ChainKind.CANTON ? props.canton().mxParty() : props.besu().mxWallet();
    if (blank(mxParty)) {
      throw new IllegalStateException("No MX destination configured for " + chain);
    }

    // Deterministic per mint, so processing the same confirmation twice re-derives
    // the same transfer id and the insert below rejects the duplicate.
    String transferKey = "transfer-" + mint.instructionId();
    long createdAtSeconds = reserveTransferTime(transferKey);
    InstructionRecord transfer = factory.buildSigned(new NewInstruction(
        chain,
        Intent.BURN_AND_MINT,
        Entity.CA,
        chain == ChainKind.CANTON ? mint.cantonAsset() : mint.asset(),
        chain == ChainKind.CANTON ? mint.cantonToParty() : mint.toParty(),
        mxParty,
        mint.amount(),
        CsiCodec.keccakUtf8(transferKey),
        CsiCodec.keccakUtf8("transfer-nonce-" + mint.instructionId()),
        transferKey,
        TRANSFER_REFERENCE_PREFIX + mint.instructionId(),
        null,
        createdAtSeconds), signers.ca());

    if (!store.insertInstruction(transfer)) {
      log.info("Stage: transfer {} for mint {} already exists", transfer.instructionId(), mint.instructionId());
      return;
    }
    audit.append(transfer.instructionId(), "FUNDED", LifecycleStatus.FUNDED,
        "Transfer CA→MX initiated on " + chain + " from mint " + mint.instructionId(), null, null, transfer);
    audit.append(mint.instructionId(), "TRANSFER_INITIATED", LifecycleStatus.MINTED,
        "Transfer " + transfer.instructionId() + " created for CA→MX", null, null, null);
  }

  /** createdAt (epoch seconds) for the transfer after a mint: reserved once, read back on retries. */
  private long reserveTransferTime(String transferKey) {
    long nowMs = clock.millis();
    if (store.reserveIdempotency(transferKey, null, nowMs, nowMs + 86_400_000L)) {
      return nowMs / 1000;
    }
    return store.findIdempotency(transferKey)
        .map(r -> r.createdAt() / 1000)
        .orElseThrow(() -> new IllegalStateException("Transfer reservation " + transferKey + " vanished"));
  }

  void handleTransferred(InstructionRecord transfer) {
    if (transfer.intent() != Intent.BURN_AND_MINT) {
      return;
    }
    audit.append(transfer.instructionId(), "TRANSFER_COMPLETE", LifecycleStatus.TRANSFERRED,
        "Transfer confirmed, MX wallet " + nativeOr(transfer.cantonToParty(), transfer.toParty()) + " funded",
        null, null, null);
    String ref = transfer.reference();
    if (ref != null && ref.startsWith(TRANSFER_REFERENCE_PREFIX)) {
      String mintId = ref.substring(TRANSFER_REFERENCE_PREFIX.length());
      audit.append(mintId, "TRANSFER_COMPLETE", LifecycleStatus.MINTED,
          "Auto-transfer to MX confirmed — " + transfer.instructionId().substring(0, 10) + "...", null, null, null);
    }
  }

  void handleBurned(InstructionRecord burn) {
    if (burn.intent() != Intent.BURN_ONLY) {
      audit.append(burn.instructionId(), "RECONCILED", LifecycleStatus.BURNED,
          "Burn confirmed for entity=" + burn.entity(), null, null, null);
      return;
    }
    long now = clock.millis();
    Optional<RedemptionPosting> posting = store.findPosting(burn.instructionId());
    if (posting.isPresent() && posting.get().status() == PostingStatus.PENDING) {
      RedemptionPosting p = posting.get();
      store.markPosted(burn.instructionId(), now);
      RedemptionPosting after = new RedemptionPosting(p.instructionId(), PostingStatus.POSTED, p.cadAmount(),
          p.fxRate(), p.fxSource(), p.fxTimestamp(), p.mxnAmount(), p.beneficiary(), p.reference(), p.createdAt(),
          now, now);
      audit.append(burn.instructionId(), "MXN_POSTED", LifecycleStatus.BURNED,
          "Off-chain MXN disbursement posted (simulated): " + Amounts.formatUnits(p.mxnAmount()) + " MXN at "
              + new com.sample.tokenizedcash.domain.FxRate(p.fxRate(), p.fxSource(), p.fxTimestamp()).display()
              + " (" + p.fxSource() + ")",
          null, p, after);
      posting = Optional.of(after);
    } else if (posting.isEmpty()) {
      log.warn("Stage: no redemption posting found for {}", burn.instructionId());
    }

    Release released = releaseCollateralFor(burn);
    BigInteger collateralReleased = released == null ? BigInteger.ZERO : released.amount();
    BigInteger mxnPosted = posting.map(RedemptionPosting::mxnAmount).orElse(BigInteger.ZERO);
    boolean matched = collateralReleased.equals(burn.amount()) && posting.isPresent();
    Reconciliation reconciliation = new Reconciliation(burn.instructionId(),
        matched ? ReconciliationStatus.MATCHED : ReconciliationStatus.MISMATCH,
        burn.amount(), collateralReleased, mxnPosted, posting.map(RedemptionPosting::fxRate).orElse(0L),
        burn.chainRef() != null ? burn.chainRef() : burn.txHash(),
        released == null ? null : released.lastMintId(),
        released == null ? null : released.lastAccountRef(),
        clock.millis());
    store.upsertReconciliation(reconciliation);
    audit.append(burn.instructionId(), "RECONCILED", LifecycleStatus.BURNED,
        matched
            ? "Reconciled: " + Amounts.formatUnits(burn.amount()) + " tCAD burned = "
                + Amounts.formatUnits(collateralReleased) + " CAD released + " + Amounts.formatUnits(mxnPosted)
                + " MXN posted"
            : "Reconciliation MISMATCH: burned " + Amounts.formatUnits(burn.amount()) + " tCAD, collateral "
                + Amounts.formatUnits(collateralReleased) + " CAD, MXN " + Amounts.formatUnits(mxnPosted),
        null, null, reconciliation);
  }

  record Release(BigInteger amount, String lastMintId, String lastAccountRef) {}

  /** Releases LOCKED collateral oldest-first (fully or partially) to cover the burned amount. */
  private Release releaseCollateralFor(InstructionRecord burn) {
    BigInteger target = burn.amount();
    BigInteger released = BigInteger.ZERO;
    String lastMintId = null;
    String lastAccountRef = null;
    for (CollateralLock lock : store.lockedCollateralForUpdate()) {
      if (released.compareTo(target) >= 0) {
        break;
      }
      BigInteger needed = target.subtract(released);
      long now = clock.millis();
      CollateralLock after;
      String detail;
      if (lock.cadAmount().compareTo(needed) <= 0) {
        after = new CollateralLock(lock.instructionId(), CollateralStatus.RELEASED, lock.currency(), lock.cadAmount(),
            lock.releasedAmount(), lock.accountRef(), lock.reference(), lock.lockedAt(), now, now);
        detail = "CAD collateral fully released from " + lock.accountRef() + " — "
            + Amounts.formatUnits(lock.cadAmount()) + " CAD";
        released = released.add(lock.cadAmount());
      } else {
        BigInteger remaining = lock.cadAmount().subtract(needed);
        BigInteger totalReleased = (lock.releasedAmount() == null ? BigInteger.ZERO : lock.releasedAmount()).add(needed);
        after = new CollateralLock(lock.instructionId(), CollateralStatus.LOCKED, lock.currency(), remaining,
            totalReleased, lock.accountRef(), lock.reference(), lock.lockedAt(), lock.releasedAt(), now);
        detail = "CAD collateral partially released from " + lock.accountRef() + " — "
            + Amounts.formatUnits(needed) + " CAD released, " + Amounts.formatUnits(remaining) + " CAD still locked";
        released = released.add(needed);
      }
      store.updateCollateral(after);
      audit.append(lock.instructionId(),
          after.status() == CollateralStatus.RELEASED ? "COLLATERAL_RELEASED" : "COLLATERAL_PARTIAL_RELEASE",
          LifecycleStatus.BURNED, detail + " (burn " + burn.instructionId() + ")", null, lock, after);
      lastMintId = lock.instructionId();
      lastAccountRef = lock.accountRef();
    }
    if (released.signum() == 0) {
      log.warn("Stage: no LOCKED collateral found for burn {}", burn.instructionId());
      return null;
    }
    return new Release(released, lastMintId, lastAccountRef);
  }

  private static String nativeOr(String nativeId, String address) {
    return blank(nativeId) ? address : nativeId;
  }

  private static boolean blank(String s) {
    return s == null || s.isBlank();
  }
}
