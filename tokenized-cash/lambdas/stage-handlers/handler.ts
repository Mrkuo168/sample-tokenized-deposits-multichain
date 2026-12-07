import { EventBridgeEvent } from "aws-lambda";
import { keccak256 as ethKeccak256 } from "ethers";
import { buildSignedInstruction } from "../../lib/instruction";
import { KmsSigner } from "../../lib/kmsSigner";
import { putInstruction, putIdempotency, getIdempotency, getInstruction, updateStatus, putAudit, getRedemptionPosting, updateRedemptionPostingStatus, getCollateralLock, updateCollateralLockStatus, queryLockedCollateral, putReconciliation } from "../../lib/dynamo";
import { CHAIN, parseChain, INTENT, LIFECYCLE_STATUS, ENTITY, POSTING_STATUS, COLLATERAL_STATUS, RECONCILIATION_STATUS } from "../../lib/constants";
import { ReconciliationRecord } from "../../lib/types";

// Format smallest-unit bigint to readable token units (18 decimals).
function formatUnits(raw: string | bigint): string {
  const s = raw.toString();
  if (s.length <= 18) return `0.${s.padStart(18, "0").replace(/0+$/, "") || "0"}`;
  const whole = s.slice(0, s.length - 18);
  const frac = s.slice(s.length - 18).replace(/0+$/, "");
  return frac ? `${whole}.${frac}` : whole;
}

const KMS_KEY_ID_CA = process.env.KMS_KEY_ID_CA!;
const MX_WALLET = process.env.MX_WALLET!;
const CANTON_MX_PARTY = process.env.CANTON_MX_PARTY || "";

const caSigner = new KmsSigner(KMS_KEY_ID_CA);

interface LifecycleDetail {
  instructionId: string;
  chain?: string; // absent on events from pre-multichain watchers = BESU
  status: string;
  intent: number;
  entity: string;
  asset: string;
  amount: string;
  fromParty: string;
  toParty: string;
  txHash?: string;
}

export async function handler(
  event: EventBridgeEvent<"SettlementLifecycle", LifecycleDetail>
): Promise<void> {
  const detail = event.detail;
  console.log(`Stage handler: ${detail.instructionId} status=${detail.status} entity=${detail.entity}`);

  switch (detail.status) {
    case LIFECYCLE_STATUS.MINTED:
      await handleMinted(detail);
      break;
    case LIFECYCLE_STATUS.TRANSFERRED:
      await handleTransferred(detail);
      break;
    case LIFECYCLE_STATUS.BURNED:
      await handleBurned(detail);
      break;
    default:
      console.log(`Stage handler: no action for status=${detail.status}`);
  }
}

async function handleMinted(detail: LifecycleDetail): Promise<void> {
  // After MINT on CA side → initiate BURN_AND_MINT (transfer CA→MX) on the same chain.
  if (detail.entity !== ENTITY.CA) return;

  const chain = parseChain(detail.chain, CHAIN.BESU);
  const mint = chain === CHAIN.CANTON ? await getInstruction(detail.instructionId) : null;
  if (chain === CHAIN.CANTON && !mint?.cantonToParty) {
    throw new Error(`Canton mint ${detail.instructionId} has no cantonToParty`);
  }
  const mxParty = chain === CHAIN.CANTON ? CANTON_MX_PARTY : MX_WALLET;
  if (!mxParty) throw new Error(`No MX destination configured for ${chain}`);

  // EventBridge delivers at least once. Make the transfer instruction
  // deterministic per mint so a redelivered MINTED event re-derives the same
  // instructionId and the conditional put below rejects the duplicate:
  //   - nonce and messageDigest come from the mint id
  //   - createdAt comes from a reservation written by the first delivery
  const transferKey = `transfer-${detail.instructionId}`;
  const createdAtSeconds = await reserveTransferTime(transferKey);
  const nonce = ethKeccak256(new TextEncoder().encode(`transfer-nonce-${detail.instructionId}`));
  const messageDigest = ethKeccak256(new TextEncoder().encode(transferKey));

  const record = await buildSignedInstruction(
    {
      chain,
      intent: INTENT.BURN_AND_MINT,
      entity: ENTITY.CA,
      // Besu: token address + CA wallet that just got minted.
      // Canton: instrument symbol + CA party id that just got minted.
      asset: chain === CHAIN.CANTON ? mint!.cantonAsset : detail.asset,
      fromParty: chain === CHAIN.CANTON ? mint!.cantonToParty : detail.toParty,
      toParty: mxParty,
      amount: BigInt(detail.amount),
      messageDigest,
      nonce,
      idempotencyKey: transferKey,
      reference: `transfer from mint ${detail.instructionId}`,
      createdAtSeconds,
    },
    caSigner
  );

  try {
    await putInstruction(record);
  } catch (err: any) {
    if (err?.name === "ConditionalCheckFailedException") {
      console.log(`Stage: transfer ${record.pk} for mint ${detail.instructionId} already exists (duplicate MINTED event)`);
      return;
    }
    throw err;
  }
  await putAudit({
    pk: record.pk,
    sk: `AUDIT#${Date.now()}#FUNDED`,
    status: LIFECYCLE_STATUS.FUNDED,
    timestamp: Date.now(),
    detail: `Transfer CA→MX initiated on ${chain} from mint ${detail.instructionId}`,
  });

  await putAudit({
    pk: detail.instructionId,
    sk: `AUDIT#${Date.now()}#TRANSFER_INITIATED`,
    status: LIFECYCLE_STATUS.MINTED,
    timestamp: Date.now(),
    detail: `Transfer ${record.pk} created for CA→MX`,
  });

  console.log(`Stage: created transfer ${record.pk} (CA→MX) on ${chain}`);
}

/**
 * Returns the createdAt (epoch seconds) to use for the transfer that follows a
 * mint. The first delivery reserves it; redeliveries read it back, so every
 * attempt derives the same CSI and instructionId.
 */
async function reserveTransferTime(transferKey: string): Promise<number> {
  const nowMs = Date.now();
  const reserved = await putIdempotency({
    pk: transferKey,
    sk: "IDEMPOTENCY",
    instructionId: "",
    createdAt: nowMs,
    ttl: Math.floor(nowMs / 1000) + 86400,
  });
  if (reserved) return Math.floor(nowMs / 1000);
  const existing = await getIdempotency(transferKey);
  if (!existing) throw new Error(`Transfer reservation ${transferKey} vanished`);
  return Math.floor(existing.createdAt / 1000);
}

async function handleTransferred(detail: LifecycleDetail): Promise<void> {
  // After BURN_AND_MINT confirmed → MX now has tokens.
  if (detail.intent !== INTENT.BURN_AND_MINT) return;

  console.log(`Stage: transfer confirmed ${detail.instructionId}, MX has tokens at ${detail.toParty}`);

  await putAudit({
    pk: detail.instructionId,
    sk: `AUDIT#${Date.now()}#TRANSFER_COMPLETE`,
    status: LIFECYCLE_STATUS.TRANSFERRED,
    timestamp: Date.now(),
    detail: `Transfer confirmed, MX wallet ${detail.toParty} funded`,
  });

  // Add audit to the original mint so it shows the transfer completed.
  const transfer = await getInstruction(detail.instructionId);
  const mintId = transfer?.reference?.replace("transfer from mint ", "");
  if (mintId) {
    await putAudit({
      pk: mintId,
      sk: `AUDIT#${Date.now()}#TRANSFER_COMPLETE`,
      status: LIFECYCLE_STATUS.MINTED,
      timestamp: Date.now(),
      detail: `Auto-transfer to MX confirmed — ${detail.instructionId.slice(0, 10)}...`,
    });
  }
}

async function handleBurned(detail: LifecycleDetail): Promise<void> {
  // Final burn confirmed. For a redemption (BURN_ONLY), the on-chain claim is now
  // destroyed, so post the off-chain MXN disbursement (simulated) before reconciling.
  console.log(`Stage: burn confirmed ${detail.instructionId}, entity=${detail.entity}`);

  if (detail.intent === INTENT.BURN_ONLY) {
    const posting = await getRedemptionPosting(detail.instructionId);
    if (posting && posting.status === POSTING_STATUS.PENDING) {
      const postedAt = Date.now();
      await updateRedemptionPostingStatus(detail.instructionId, POSTING_STATUS.POSTED, { postedAt });
      await putAudit({
        pk: detail.instructionId,
        sk: `AUDIT#${Date.now()}#MXN_POSTED`,
        status: LIFECYCLE_STATUS.BURNED,
        timestamp: postedAt,
        detail:
          `Off-chain MXN disbursement posted (simulated): ${formatUnits(posting.mxnAmount)} MXN ` +
          `at ${posting.fxRate / 1000} CAD→MXN (${posting.fxSource})`,
      });
    } else if (!posting) {
      console.warn(`Stage: no redemption posting found for ${detail.instructionId} (legacy redeem?)`);
    }

    // Release CA collateral and write reconciliation record.
    const collateralResult = await releaseCollateralForBurn(detail);

    // Reconciliation: compare on-chain burn with off-chain obligations.
    const reconciledAt = Date.now();
    const collateralReleased = collateralResult?.cadAmount || "0";
    const mxnPosted = posting?.mxnAmount || "0";
    const amountsMatch = collateralReleased === detail.amount && posting != null;

    const reconciliation: ReconciliationRecord = {
      pk: detail.instructionId,
      sk: "RECONCILIATION",
      status: amountsMatch ? RECONCILIATION_STATUS.MATCHED : RECONCILIATION_STATUS.MISMATCH,
      burnAmount: detail.amount,
      collateralReleased,
      mxnPosted,
      fxRate: posting?.fxRate || 0,
      burnTxHash: detail.txHash,
      mintInstructionId: collateralResult?.mintId,
      collateralAccountRef: collateralResult?.accountRef,
      reconciledAt,
    };
    await putReconciliation(reconciliation);

    await putAudit({
      pk: detail.instructionId,
      sk: `AUDIT#${Date.now()}#RECONCILED`,
      status: LIFECYCLE_STATUS.BURNED,
      timestamp: reconciledAt,
      detail: amountsMatch
        ? `Reconciled: ${formatUnits(detail.amount)} tCAD burned = ${formatUnits(collateralReleased)} CAD released + ${formatUnits(mxnPosted)} MXN posted`
        : `Reconciliation MISMATCH: burned ${formatUnits(detail.amount)} tCAD, collateral ${formatUnits(collateralReleased)} CAD, MXN ${formatUnits(mxnPosted)}`,
    });
  } else {
    await putAudit({
      pk: detail.instructionId,
      sk: `AUDIT#${Date.now()}#RECONCILED`,
      status: LIFECYCLE_STATUS.BURNED,
      timestamp: Date.now(),
      detail: `Burn confirmed for entity=${detail.entity}`,
    });
  }
}

interface CollateralReleaseResult {
  mintId: string;
  cadAmount: string;
  accountRef: string;
}

async function releaseCollateralForBurn(detail: LifecycleDetail): Promise<CollateralReleaseResult | null> {
  // Find any LOCKED collateral and release (fully or partially) to cover the burn amount.
  const locked = await queryLockedCollateral();

  if (locked.length === 0) {
    console.warn(`Stage: no LOCKED collateral found`);
    return null;
  }

  // Sort oldest first (FIFO — release earliest collateral first).
  locked.sort((a, b) => (a.lockedAt || 0) - (b.lockedAt || 0));

  const burnAmount = BigInt(detail.amount);
  let released = BigInt(0);
  let lastMintId = "";
  let lastAccountRef = "";

  for (const lock of locked) {
    if (released >= burnAmount) break;

    const lockAmount = BigInt(lock.cadAmount);
    const mintId = lock.pk;
    const releasedAt = Date.now();
    const needed = burnAmount - released;

    if (lockAmount <= needed) {
      // Full release of this collateral record.
      await updateCollateralLockStatus(mintId, COLLATERAL_STATUS.RELEASED, { releasedAt });
      await putAudit({
        pk: mintId,
        sk: `AUDIT#${Date.now()}#COLLATERAL_RELEASED`,
        status: LIFECYCLE_STATUS.BURNED,
        timestamp: releasedAt,
        detail: `CAD collateral fully released from ${lock.accountRef} — ${formatUnits(lock.cadAmount)} CAD`,
      });
      released += lockAmount;
      console.log(`Stage: collateral fully released for mint ${mintId.slice(0, 10)}...`);
    } else {
      // Partial release — reduce the locked amount, keep status LOCKED.
      const remaining = lockAmount - needed;
      await updateCollateralLockStatus(mintId, COLLATERAL_STATUS.LOCKED, {
        cadAmount: remaining.toString(),
        releasedAmount: needed.toString(),
      });
      await putAudit({
        pk: mintId,
        sk: `AUDIT#${Date.now()}#COLLATERAL_PARTIAL_RELEASE`,
        status: LIFECYCLE_STATUS.BURNED,
        timestamp: releasedAt,
        detail: `CAD collateral partially released from ${lock.accountRef} — ${formatUnits(needed.toString())} CAD released, ${formatUnits(remaining.toString())} CAD still locked`,
      });
      released += needed;
      console.log(`Stage: collateral partially released for mint ${mintId.slice(0, 10)}... (${formatUnits(remaining.toString())} CAD remains locked)`);
    }

    lastMintId = mintId;
    lastAccountRef = lock.accountRef;
  }

  if (released === BigInt(0)) return null;
  return { mintId: lastMintId, cadAmount: released.toString(), accountRef: lastAccountRef };
}
