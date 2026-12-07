import { APIGatewayProxyEvent, APIGatewayProxyResult } from "aws-lambda";
import { randomBytes } from "crypto";
import { keccak256 as ethKeccak256 } from "ethers";
import { referenceIdempotencyKey, clientIdempotencyKey } from "../../lib/csi";
import { prepareInstruction, signInstruction } from "../../lib/instruction";
import { ChainRefs, resolveRefs, signingDomain } from "../../lib/chains/domain";
import { toDamlDecimal } from "../../lib/chains/canton/identity";
import { KmsSigner } from "../../lib/kmsSigner";
import {
  putInstruction,
  putIdempotency,
  getIdempotency,
  getInstruction,
  putAudit,
  putRedemptionPosting,
  putCollateralLock,
} from "../../lib/dynamo";
import { resolveFxRate, convertCadToMxn } from "../../lib/fx";
import {
  CHAIN,
  ChainKind,
  INTENT,
  LIFECYCLE_STATUS,
  POSTING_STATUS,
  COLLATERAL_STATUS,
  parseChain,
} from "../../lib/constants";
import {
  InstructionRecord,
  IdempotencyRecord,
  AuditRecord,
  MintRequest,
  RedeemRequest,
  RedemptionPostingRecord,
  CollateralLockRecord,
} from "../../lib/types";

// Format smallest-unit bigint to readable token units (18 decimals).
function formatUnits(raw: string | bigint): string {
  const s = raw.toString();
  if (s.length <= 18) return `0.${s.padStart(18, "0").replace(/0+$/, "") || "0"}`;
  const whole = s.slice(0, s.length - 18);
  const frac = s.slice(s.length - 18).replace(/0+$/, "");
  return frac ? `${whole}.${frac}` : whole;
}

const KMS_KEY_ID_CA = process.env.KMS_KEY_ID_CA!;
const KMS_KEY_ID_MX = process.env.KMS_KEY_ID_MX!;
const DEFAULT_CHAIN = parseChain(process.env.DEFAULT_CHAIN);

const caSigner = new KmsSigner(KMS_KEY_ID_CA);
const mxSigner = new KmsSigner(KMS_KEY_ID_MX);

export async function handler(event: APIGatewayProxyEvent): Promise<APIGatewayProxyResult> {
  try {
    const path = event.path;
    const body = JSON.parse(event.body || "{}");
    const clientKey = pickClientKey(event.headers, body);

    if (path === "/mint") {
      return await handleMint(body, clientKey);
    } else if (path === "/redeem") {
      return await handleRedeem(body, clientKey);
    }

    return respond(400, { error: "Unknown path" });
  } catch (err: any) {
    console.error("Intake error:", err);
    if (err.name === "ConditionalCheckFailedException") {
      return respond(409, { error: "Duplicate instruction" });
    }
    return respond(500, { error: err.message });
  }
}

// Case-insensitive header lookup (API Gateway preserves sender casing).
function headerCI(
  headers: APIGatewayProxyEvent["headers"],
  name: string
): string | undefined {
  if (!headers) return undefined;
  const lower = name.toLowerCase();
  for (const k of Object.keys(headers)) {
    if (k.toLowerCase() === lower) return headers[k] || undefined;
  }
  return undefined;
}

function pickClientKey(headers: APIGatewayProxyEvent["headers"], body: any): string | undefined {
  return headerCI(headers, "Idempotency-Key") || body?.idempotencyKey || undefined;
}

interface BusinessTuple {
  asset: string;
  amount: bigint;
  fromParty: string;
  toParty: string;
  intent: number;
  chainId: number;
}

// Opt-in idempotency: a client key or a reference yields a stable key (so retries
// dedupe and replay), while neither yields a unique key per request (so identical
// payments without an identifier are never conflated).
//
// A business reference is chain-agnostic and permanent (no TTL): it is the
// core-banking funding/debit reference, so it may back only one instruction of
// that intent on any ledger. Otherwise the same CAD funding could be minted
// once on Besu and again on Canton, or again on the same chain after 24 h.
function resolveIdempotency(
  clientKey: string | undefined,
  reference: string | undefined,
  tuple: BusinessTuple
): { idemKey: string; messageDigest: string; permanent: boolean } {
  if (clientKey) {
    return {
      idemKey: clientIdempotencyKey(clientKey),
      messageDigest: ethKeccak256(new TextEncoder().encode(clientKey)),
      permanent: false,
    };
  }
  if (reference) {
    return {
      idemKey: referenceIdempotencyKey(tuple.intent, reference),
      messageDigest: ethKeccak256(new TextEncoder().encode(reference)),
      permanent: true,
    };
  }
  const unique = "anon:" + randomBytes(32).toString("hex");
  return {
    idemKey: clientIdempotencyKey(unique),
    messageDigest: ethKeccak256(new TextEncoder().encode(unique)),
    permanent: false,
  };
}

// On a duplicate reservation, return the original instruction instead of creating
// a new one. If the key was reused for a different request (other chain, amount
// or parties), refuse rather than pretend the new request was accepted.
async function replayResponse(
  idemKey: string,
  expected: { chain: ChainKind; amount: bigint; toParty: string; fromParty?: string }
): Promise<APIGatewayProxyResult> {
  const existing = await getIdempotency(idemKey);
  if (existing?.instructionId) {
    const instr = await getInstruction(existing.instructionId);
    if (instr) {
      const sameChain = (instr.chain || CHAIN.BESU) === expected.chain;
      const sameAmount = BigInt(instr.amount) === expected.amount;
      const native = (v?: string) => (v || "").toLowerCase();
      const sameTo = native(instr.cantonToParty || instr.toParty) === native(expected.toParty);
      const sameFrom = !expected.fromParty || native(instr.cantonFromParty || instr.fromParty) === native(expected.fromParty);
      if (!sameChain || !sameAmount || !sameTo || !sameFrom) {
        return respond(409, {
          error: "Idempotency key or reference was already used for a different instruction",
          instructionId: instr.pk,
          chain: instr.chain || CHAIN.BESU,
        });
      }
      return respond(200, {
        instructionId: instr.pk,
        chain: instr.chain || CHAIN.BESU,
        status: instr.status,
        signer: instr.signer,
        fxRate: instr.fxRate,
        mxnAmount: instr.mxnAmount,
        idempotentReplay: true,
      });
    }
  }
  // Reservation exists but the instruction isn't persisted yet (concurrent in-flight request).
  return respond(409, { error: "Request already in progress; retry shortly", idempotencyKey: idemKey });
}

async function handleMint(body: MintRequest, clientKey?: string): Promise<APIGatewayProxyResult> {
  const { amount, toParty, reference, entity, segregatedAccountId } = body;
  let chain: ChainKind;
  try {
    chain = parseChain(body.chain, DEFAULT_CHAIN);
  } catch (err: any) {
    return respond(400, { error: err.message });
  }
  // Besu needs the token address; on Canton the instrument defaults to CANTON_SYMBOL.
  const asset = body.asset;
  if ((!asset && chain === CHAIN.BESU) || !amount || !toParty) {
    return respond(400, { error: "Missing required fields: asset, amount, toParty" });
  }

  const amountBigInt = parseAmount(amount);
  if (amountBigInt === null) return respond(400, { error: "amount must be a positive integer in smallest units" });
  const nonce = "0x" + randomBytes(32).toString("hex");

  let refs: ChainRefs;
  try {
    if (chain === CHAIN.CANTON) toDamlDecimal(amountBigInt);
    refs = resolveRefs(chain, { asset, toParty });
  } catch (err: any) {
    return respond(400, { error: err.message });
  }
  const domain = signingDomain(chain);

  const { idemKey, messageDigest, permanent } = resolveIdempotency(clientKey, reference, {
    asset: refs.asset,
    amount: amountBigInt,
    fromParty: refs.fromParty,
    toParty: refs.toParty,
    intent: INTENT.MINT_ONLY,
    chainId: domain.chainId,
  });

  const prepared = prepareInstruction({
    chain,
    intent: INTENT.MINT_ONLY,
    entity: entity || "CA",
    asset,
    toParty,
    amount: amountBigInt,
    messageDigest,
    nonce,
    idempotencyKey: idemKey,
    reference,
  });
  const instructionId = prepared.record.pk;

  const idempRecord: IdempotencyRecord = {
    pk: idemKey,
    sk: "IDEMPOTENCY",
    instructionId,
    createdAt: Date.now(),
    ...(permanent ? {} : { ttl: Math.floor(Date.now() / 1000) + 86400 }),
  };

  const isNew = await putIdempotency(idempRecord);
  if (!isNew) {
    return await replayResponse(idemKey, { chain, amount: amountBigInt, toParty });
  }

  // Sign with CA's KMS key (CA authorizes mints) — same key and EIP-712 envelope on both chains.
  const record = await signInstruction(prepared, caSigner);
  await putInstruction(record);

  // Off-chain collateral lock: record the segregated account backing this mint.
  // One collateral pool backs the deposit token on every chain.
  const accountRef = segregatedAccountId || "ACCT-CA-SGR-DEFAULT";
  const collateral: CollateralLockRecord = {
    pk: instructionId,
    sk: "COLLATERAL",
    status: COLLATERAL_STATUS.LOCKED,
    currency: "CAD",
    cadAmount: record.amount,
    accountRef,
    reference,
    lockedAt: Date.now(),
    updatedAt: Date.now(),
  };
  await putCollateralLock(collateral);

  await putAudit({
    pk: instructionId,
    sk: `AUDIT#${Date.now()}#FUNDED`,
    status: LIFECYCLE_STATUS.FUNDED,
    timestamp: Date.now(),
    detail: `Mint instruction created on ${chain} — ${formatUnits(record.amount)} tCAD. ` +
      `CAD collateral LOCKED in segregated account ${accountRef}`,
  });

  return respond(201, {
    instructionId,
    chain,
    status: LIFECYCLE_STATUS.FUNDED,
    signer: record.signer,
    collateral: { status: COLLATERAL_STATUS.LOCKED, accountRef },
  });
}

async function handleRedeem(body: RedeemRequest, clientKey?: string): Promise<APIGatewayProxyResult> {
  const { asset, amount, fromParty, toParty, reference, beneficiary } = body;
  let chain: ChainKind;
  try {
    chain = parseChain(body.chain, DEFAULT_CHAIN);
  } catch (err: any) {
    return respond(400, { error: err.message });
  }
  if ((!asset && chain === CHAIN.BESU) || !amount || !fromParty || !toParty) {
    return respond(400, { error: "Missing required fields: asset, amount, fromParty, toParty" });
  }

  const amountBigInt = parseAmount(amount);
  if (amountBigInt === null) return respond(400, { error: "amount must be a positive integer in smallest units" });
  const nonce = "0x" + randomBytes(32).toString("hex");

  let refs: ChainRefs;
  try {
    if (chain === CHAIN.CANTON) toDamlDecimal(amountBigInt);
    refs = resolveRefs(chain, { asset, fromParty, toParty });
  } catch (err: any) {
    return respond(400, { error: err.message });
  }
  const domain = signingDomain(chain);

  // Resolve and snapshot the FX rate BEFORE writing any state. A redemption must
  // record the rate it settled at, so if no rate is available we reject up front
  // rather than burning tokens without a recorded MXN obligation.
  let fxRate: number;
  let fxSource: string;
  let fxTimestamp: number;
  let mxnAmount: bigint;
  try {
    const fx = await resolveFxRate();
    fxRate = fx.rate;
    fxSource = fx.setBy;
    fxTimestamp = fx.effectiveAt;
    mxnAmount = convertCadToMxn(amountBigInt, fx.rate);
  } catch (err: any) {
    return respond(503, {
      error: "FX rate unavailable; cannot record redemption. Set a rate via POST /fx/rate and retry.",
      detail: err.message,
    });
  }

  const { idemKey, messageDigest, permanent } = resolveIdempotency(clientKey, reference, {
    asset: refs.asset,
    amount: amountBigInt,
    fromParty: refs.fromParty,
    toParty: refs.toParty,
    intent: INTENT.BURN_ONLY,
    chainId: domain.chainId,
  });

  const prepared = prepareInstruction({
    chain,
    intent: INTENT.BURN_ONLY,
    entity: "MX",
    asset,
    fromParty,
    toParty,
    amount: amountBigInt,
    messageDigest,
    nonce,
    idempotencyKey: idemKey,
    reference,
  });
  const instructionId = prepared.record.pk;

  const idempRecord: IdempotencyRecord = {
    pk: idemKey,
    sk: "IDEMPOTENCY",
    instructionId,
    createdAt: Date.now(),
    ...(permanent ? {} : { ttl: Math.floor(Date.now() / 1000) + 86400 }),
  };

  const isNew = await putIdempotency(idempRecord);
  if (!isNew) {
    return await replayResponse(idemKey, { chain, amount: amountBigInt, toParty, fromParty });
  }

  // Sign with MX's KMS key (MX authorizes burns/redeems of their own tokens)
  const signed = await signInstruction(prepared, mxSigner);

  const mxnBeneficiary = beneficiary || "Bank ABC Mexico — MXN Operating Account";
  const nowMs = Date.now();

  const record: InstructionRecord = {
    ...signed,
    fxRate,
    fxSource,
    fxTimestamp,
    mxnAmount: mxnAmount.toString(),
  };

  await putInstruction(record);

  // Off-chain MXN payout record: PENDING until the burn is confirmed on-chain,
  // then flipped to POSTED by the stage handler (simulated disbursement).
  const posting: RedemptionPostingRecord = {
    pk: instructionId,
    sk: "REDEMPTION",
    status: POSTING_STATUS.PENDING,
    cadAmount: record.amount,
    fxRate,
    fxSource,
    fxTimestamp,
    mxnAmount: mxnAmount.toString(),
    beneficiary: mxnBeneficiary,
    reference,
    createdAt: nowMs,
    updatedAt: nowMs,
  };
  await putRedemptionPosting(posting);

  await putAudit({
    pk: instructionId,
    sk: `AUDIT#${Date.now()}#FUNDED`,
    status: LIFECYCLE_STATUS.FUNDED,
    timestamp: Date.now(),
    detail:
      `Redeem instruction created on ${chain} — ${formatUnits(record.amount)} tCAD at ` +
      `${fxRate / 1000} CAD→MXN (${fxSource}). ` +
      `Off-chain MXN payout of ${formatUnits(mxnAmount)} MXN pending`,
  });

  return respond(201, {
    instructionId,
    chain,
    status: LIFECYCLE_STATUS.FUNDED,
    signer: record.signer,
    fxRate,
    fxSource,
    mxnAmount: mxnAmount.toString(),
    posting: { status: POSTING_STATUS.PENDING, beneficiary: mxnBeneficiary },
  });
}

/** Positive integer amount in smallest units, or null if malformed. */
export function parseAmount(amount: unknown): bigint | null {
  if (typeof amount !== "string" && typeof amount !== "number") return null;
  const text = String(amount).trim();
  if (!/^[0-9]+$/.test(text)) return null;
  const value = BigInt(text);
  return value > 0n ? value : null;
}

function respond(statusCode: number, body: object): APIGatewayProxyResult {
  return {
    statusCode,
    headers: {
      "Content-Type": "application/json",
      "Access-Control-Allow-Origin": "*",
    },
    body: JSON.stringify(body),
  };
}
