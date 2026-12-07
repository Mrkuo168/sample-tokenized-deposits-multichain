import { recoverAddress } from "ethers";
import { buildCsi, hashTypedData } from "../../csi";
import { InstructionRecord } from "../../types";
import { KmsSigner } from "../../kmsSigner";
import { signingDomain } from "../domain";
import { CHAIN, INTENT } from "../../constants";
import { cantonEnv } from "../index";
import { cantonInstrumentAddress, cantonPartyAddress } from "./identity";

const ZERO_ADDRESS = "0x" + "00".repeat(20);

/** Signer address (lower case) -> intent bit mask, as KeyRegistry.roleMask on Besu. */
export type SignerRoles = Map<string, number>;

/** Same split as the Besu deployment: CA signs mints and transfers, MX signs redemptions only. */
export const ROLE_CA = (1 << INTENT.MINT_ONLY) | (1 << INTENT.BURN_AND_MINT);
export const ROLE_MX = 1 << INTENT.BURN_ONLY;

/**
 * On Besu the settlement contract checks the CSI's EIP-712 signature on-chain.
 * Canton has no such check: the relayer's Ledger API user can act as the bank's
 * parties. So the Canton relayer re-derives the CSI from the stored record and
 * refuses anything that is not signed by one of the bank's KMS keys, whose
 * instructionId does not match its fields, whose Canton party ids do not match
 * the signed addresses, or that has expired. It also enforces the per-intent
 * signer roles that KeyRegistry enforces on Besu, so the redemption (MX) key
 * cannot mint on Canton. A forged or edited DynamoDB item therefore cannot move tokens.
 */
export function verifyCantonInstruction(
  rec: InstructionRecord,
  signerRoles: SignerRoles,
  env: NodeJS.ProcessEnv = process.env,
  nowSeconds: number = Math.floor(Date.now() / 1000)
): void {
  if (!rec.signature) throw new Error("CSI is not signed");
  const domain = signingDomain(CHAIN.CANTON, env);
  if (Number(rec.chainId) !== domain.chainId) throw new Error(`CSI chainId ${rec.chainId} is not the Canton domain`);

  const csi = buildCsi({
    messageDigest: rec.messageDigest,
    asset: rec.asset,
    amount: BigInt(rec.amount),
    fromParty: rec.fromParty,
    toParty: rec.toParty,
    valueTime: Number(rec.valueTime),
    createdAt: Number(rec.createdAt),
    expiry: Number(rec.expiry),
    intent: Number(rec.intent),
    chainId: Number(rec.chainId),
    nonce: rec.nonce,
  });
  if (csi.instructionId.toLowerCase() !== rec.pk.toLowerCase()) throw new Error("instructionId does not match CSI fields");
  if (csi.expiry < nowSeconds) throw new Error("CSI has expired");
  // Same bounds as SettlementConsumer on Besu: at most 1 day of validity, 5 minutes of clock skew.
  if (csi.expiry <= csi.createdAt || csi.expiry - csi.createdAt > 86_400) throw new Error("CSI validity window is too long");
  if (csi.createdAt > nowSeconds + 300) throw new Error("CSI is dated in the future");

  const cfg = cantonEnv(env);
  const same = (a: string, b: string) => a.toLowerCase() === b.toLowerCase();
  if (!same(rec.asset, cantonInstrumentAddress(cfg.issuerParty, rec.cantonAsset || cfg.symbol)) || (rec.cantonAsset && rec.cantonAsset !== cfg.symbol)) {
    throw new Error("Canton instrument does not match the signed asset");
  }
  const expectAddr = (party: string | undefined) => (party ? cantonPartyAddress(party) : ZERO_ADDRESS);
  if (!same(rec.toParty, expectAddr(rec.cantonToParty))) throw new Error("cantonToParty does not match the signed toParty");
  if (!same(rec.fromParty, expectAddr(rec.cantonFromParty))) throw new Error("cantonFromParty does not match the signed fromParty");

  const recovered = recoverAddress(hashTypedData(csi, domain.verifyingContract), rec.signature);
  const roles = signerRoles.get(recovered.toLowerCase());
  if (roles === undefined) throw new Error(`CSI signer ${recovered} is not an authorized bank key`);
  if (!Number.isInteger(csi.intent) || csi.intent < 0 || csi.intent > 7 || (roles & (1 << csi.intent)) === 0) {
    throw new Error(`CSI signer ${recovered} is not authorized for intent ${csi.intent}`);
  }
}

let signersCache: Promise<SignerRoles> | undefined;

/** Parses CANTON_ALLOWED_SIGNERS: comma list of `address:roleMask`. A missing mask fails closed. */
export function parseSignerRoles(value: string): SignerRoles {
  const roles: SignerRoles = new Map();
  for (const entry of value.split(",").map((s) => s.trim()).filter(Boolean)) {
    const m = /^(0x[0-9a-fA-F]{40}):([0-9]+)$/.exec(entry);
    if (!m) throw new Error(`CANTON_ALLOWED_SIGNERS entry must be address:roleMask, got ${entry}`);
    roles.set(m[1].toLowerCase(), Number(m[2]));
  }
  return roles;
}

/**
 * The bank's CSI signing keys and their intent roles: CANTON_ALLOWED_SIGNERS
 * if set, else KMS_KEY_ID_CA (mint + transfer) and KMS_KEY_ID_MX (redeem).
 */
export function cantonAllowedSigners(env: NodeJS.ProcessEnv = process.env): Promise<SignerRoles> {
  if (env.CANTON_ALLOWED_SIGNERS) {
    try {
      return Promise.resolve(parseSignerRoles(env.CANTON_ALLOWED_SIGNERS));
    } catch (err) {
      return Promise.reject(err);
    }
  }
  if (!signersCache) {
    const keys = ([[env.KMS_KEY_ID_CA, ROLE_CA], [env.KMS_KEY_ID_MX, ROLE_MX]] as const).filter(([k]) => !!k);
    if (keys.length === 0) return Promise.reject(new Error("No CSI signing keys configured (KMS_KEY_ID_CA / KMS_KEY_ID_MX)"));
    signersCache = Promise.all(keys.map(async ([k, role]) => [(await new KmsSigner(k!).getAddress()).toLowerCase(), role] as const))
      .then((entries) => {
        const roles: SignerRoles = new Map();
        for (const [addr, role] of entries) roles.set(addr, (roles.get(addr) ?? 0) | role);
        return roles;
      })
      .catch((err) => {
        signersCache = undefined;
        throw err;
      });
  }
  return signersCache;
}
