import { recoverAddress } from "ethers";
import { buildCsi, hashTypedData } from "../../csi";
import { InstructionRecord } from "../../types";
import { KmsSigner } from "../../kmsSigner";
import { signingDomain } from "../domain";
import { CHAIN } from "../../constants";
import { cantonEnv } from "../index";
import { cantonInstrumentAddress, cantonPartyAddress } from "./identity";

const ZERO_ADDRESS = "0x" + "00".repeat(20);

/**
 * On Besu the settlement contract checks the CSI's EIP-712 signature on-chain.
 * Canton has no such check: the relayer's Ledger API user can act as the bank's
 * parties. So the Canton relayer re-derives the CSI from the stored record and
 * refuses anything that is not signed by one of the bank's KMS keys, whose
 * instructionId does not match its fields, whose Canton party ids do not match
 * the signed addresses, or that has expired. A forged or edited DynamoDB item
 * therefore cannot move tokens.
 */
export function verifyCantonInstruction(
  rec: InstructionRecord,
  allowedSigners: string[],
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

  const cfg = cantonEnv(env);
  const same = (a: string, b: string) => a.toLowerCase() === b.toLowerCase();
  if (!same(rec.asset, cantonInstrumentAddress(cfg.issuerParty, rec.cantonAsset || cfg.symbol)) || (rec.cantonAsset && rec.cantonAsset !== cfg.symbol)) {
    throw new Error("Canton instrument does not match the signed asset");
  }
  const expectAddr = (party: string | undefined) => (party ? cantonPartyAddress(party) : ZERO_ADDRESS);
  if (!same(rec.toParty, expectAddr(rec.cantonToParty))) throw new Error("cantonToParty does not match the signed toParty");
  if (!same(rec.fromParty, expectAddr(rec.cantonFromParty))) throw new Error("cantonFromParty does not match the signed fromParty");

  const recovered = recoverAddress(hashTypedData(csi, domain.verifyingContract), rec.signature);
  if (!allowedSigners.some((s) => same(s, recovered))) throw new Error(`CSI signer ${recovered} is not an authorized bank key`);
}

let signersCache: Promise<string[]> | undefined;

/**
 * Addresses of the bank's CSI signing keys: CANTON_ALLOWED_SIGNERS (comma list)
 * if set, else the public keys of KMS_KEY_ID_CA / KMS_KEY_ID_MX.
 */
export function cantonAllowedSigners(env: NodeJS.ProcessEnv = process.env): Promise<string[]> {
  if (env.CANTON_ALLOWED_SIGNERS) {
    return Promise.resolve(env.CANTON_ALLOWED_SIGNERS.split(",").map((s) => s.trim()).filter(Boolean));
  }
  if (!signersCache) {
    const keyIds = [env.KMS_KEY_ID_CA, env.KMS_KEY_ID_MX].filter((k): k is string => !!k);
    if (keyIds.length === 0) return Promise.reject(new Error("No CSI signing keys configured (KMS_KEY_ID_CA / KMS_KEY_ID_MX)"));
    signersCache = Promise.all(keyIds.map((k) => new KmsSigner(k).getAddress())).catch((err) => {
      signersCache = undefined;
      throw err;
    });
  }
  return signersCache;
}
