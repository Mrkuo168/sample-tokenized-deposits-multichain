import { buildCsi, hashTypedData } from "./csi";
import { KmsSigner } from "./kmsSigner";
import { ChainKind, LIFECYCLE_STATUS } from "./constants";
import { InstructionRecord } from "./types";
import { resolveRefs, signingDomain } from "./chains/domain";

export interface NewInstruction {
  chain: ChainKind;
  intent: number;
  entity: string;
  asset?: string; // Besu: token address; Canton: instrument symbol (optional)
  fromParty?: string; // Besu: address (zero for mints); Canton: party id
  toParty: string;
  amount: bigint;
  messageDigest: string;
  nonce: string;
  idempotencyKey: string;
  reference?: string;
  ttlSeconds?: number;
  /** CSI createdAt/valueTime (epoch seconds). Defaults to now; fixed by callers that need a deterministic instructionId. */
  createdAtSeconds?: number;
}

export interface PreparedInstruction {
  record: InstructionRecord; // FUNDED record, signature/signer not yet set
  digest: string; // EIP-712 digest to sign
}

/**
 * Builds a Canonical Settlement Instruction for the target chain and its FUNDED
 * record. Used by the intake API and by the stage handler, so both ledgers
 * share one instruction format, one signing path and one state machine.
 */
export function prepareInstruction(input: NewInstruction, env: NodeJS.ProcessEnv = process.env): PreparedInstruction {
  const refs = resolveRefs(input.chain, input, env);
  const domain = signingDomain(input.chain, env);
  const now = input.createdAtSeconds ?? Math.floor(Date.now() / 1000);

  const csi = buildCsi({
    messageDigest: input.messageDigest,
    asset: refs.asset,
    amount: input.amount,
    fromParty: refs.fromParty,
    toParty: refs.toParty,
    valueTime: now,
    createdAt: now,
    expiry: now + (input.ttlSeconds ?? 3600),
    intent: input.intent,
    chainId: domain.chainId,
    nonce: input.nonce,
  });

  const nowMs = Date.now();

  const record: InstructionRecord = {
    pk: csi.instructionId,
    sk: "INSTRUCTION",
    status: LIFECYCLE_STATUS.FUNDED,
    chain: input.chain,
    entity: input.entity,
    intent: csi.intent,
    asset: csi.asset,
    amount: csi.amount.toString(),
    fromParty: csi.fromParty,
    toParty: csi.toParty,
    valueTime: csi.valueTime,
    createdAt: csi.createdAt,
    expiry: csi.expiry,
    chainId: csi.chainId,
    nonce: csi.nonce,
    messageDigest: csi.messageDigest,
    idempotencyKey: input.idempotencyKey,
    reference: input.reference,
    updatedAt: nowMs,
    createdTimestamp: nowMs,
    gsiStatus: `STATUS#${LIFECYCLE_STATUS.FUNDED}`,
  };
  if (refs.cantonAsset) record.cantonAsset = refs.cantonAsset;
  if (refs.cantonFromParty) record.cantonFromParty = refs.cantonFromParty;
  if (refs.cantonToParty) record.cantonToParty = refs.cantonToParty;
  return { record, digest: hashTypedData(csi, domain.verifyingContract) };
}

/** Signs a prepared instruction with the entity's KMS key (EIP-712). */
export async function signInstruction(prepared: PreparedInstruction, signer: KmsSigner): Promise<InstructionRecord> {
  const sig = await signer.signDigest(prepared.digest);
  return { ...prepared.record, signature: sig.signature, signer: sig.signer };
}

export async function buildSignedInstruction(
  input: NewInstruction,
  signer: KmsSigner,
  env: NodeJS.ProcessEnv = process.env
): Promise<InstructionRecord> {
  return signInstruction(prepareInstruction(input, env), signer);
}
