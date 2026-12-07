import { CANTON_CHAIN_ID, CHAIN, CHAIN_ID, ChainKind } from "../constants";
import { cantonEnv } from "./index";
import { cantonInstrumentAddress, cantonPartyAddress, cantonVerifyingContract, isCantonPartyId } from "./canton/identity";

/** EIP-712 domain (chainId + verifyingContract) used to sign CSIs for a chain. */
export interface SigningDomain {
  chainId: number;
  verifyingContract: string;
}

export function signingDomain(chain: ChainKind, env: NodeJS.ProcessEnv = process.env): SigningDomain {
  if (chain === CHAIN.CANTON) {
    const { issuerParty } = cantonEnv(env);
    if (!issuerParty) throw new Error("CANTON_ISSUER_PARTY is not set");
    return {
      chainId: parseInt(env.CANTON_CHAIN_ID || String(CANTON_CHAIN_ID)),
      verifyingContract: cantonVerifyingContract(issuerParty),
    };
  }
  return {
    chainId: parseInt(env.ALLOWED_CHAIN_ID || String(CHAIN_ID)),
    verifyingContract: env.SETTLEMENT_CONTRACT!,
  };
}

const ZERO_ADDRESS = "0x" + "00".repeat(20);

/**
 * Party/asset references for one CSI. On Besu they are EVM addresses. On
 * Canton the CSI carries derived addresses and the native ids ride alongside.
 */
export interface ChainRefs {
  asset: string;
  fromParty: string;
  toParty: string;
  cantonAsset?: string;
  cantonFromParty?: string;
  cantonToParty?: string;
}

export function resolveRefs(
  chain: ChainKind,
  input: { asset?: string; fromParty?: string; toParty: string },
  env: NodeJS.ProcessEnv = process.env
): ChainRefs {
  if (chain !== CHAIN.CANTON) {
    return { asset: input.asset!, fromParty: input.fromParty || ZERO_ADDRESS, toParty: input.toParty };
  }
  const cfg = cantonEnv(env);
  if (!cfg.issuerParty) throw new Error("Canton is not enabled in this deployment (CANTON_ISSUER_PARTY is not set)");
  const symbol = input.asset || cfg.symbol;
  if (symbol !== cfg.symbol) throw new Error(`Unknown Canton instrument ${symbol}; this deployment issues ${cfg.symbol}`);
  for (const [field, value] of [["toParty", input.toParty], ["fromParty", input.fromParty]] as const) {
    if (value && !isCantonPartyId(value)) throw new Error(`${field} is not a Canton party id: ${value}`);
  }
  return {
    asset: cantonInstrumentAddress(cfg.issuerParty, symbol),
    fromParty: input.fromParty ? cantonPartyAddress(input.fromParty) : ZERO_ADDRESS,
    toParty: cantonPartyAddress(input.toParty),
    cantonAsset: symbol,
    cantonFromParty: input.fromParty,
    cantonToParty: input.toParty,
  };
}
