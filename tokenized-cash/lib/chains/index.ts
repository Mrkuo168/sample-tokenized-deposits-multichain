import { SecretsManagerClient, GetSecretValueCommand } from "@aws-sdk/client-secrets-manager";
import { CHAIN, ChainKind } from "../constants";
import { ChainAdapter } from "./types";
import { BesuAdapter, besuConfigFromEnv } from "./besu";
import { CantonAdapter } from "./canton/adapter";
import { LedgerClient, TokenProvider } from "./canton/ledgerClient";

export * from "./types";

export interface CantonEnv {
  ledgerUrl: string;
  userId: string;
  packageName: string;
  issuerParty: string;
  caParty?: string;
  mxParty?: string;
  symbol: string;
  synchronizerId?: string;
  tokenSecretArn?: string;
  staticToken?: string;
}

export function cantonEnv(env: NodeJS.ProcessEnv = process.env): CantonEnv {
  return {
    ledgerUrl: env.CANTON_LEDGER_URL || "",
    userId: env.CANTON_USER_ID || "tokenized-cash-relayer",
    packageName: env.CANTON_PACKAGE_NAME || "deposit-token",
    issuerParty: env.CANTON_ISSUER_PARTY || "",
    caParty: env.CANTON_CA_PARTY,
    mxParty: env.CANTON_MX_PARTY,
    symbol: env.CANTON_SYMBOL || "tCAD",
    synchronizerId: env.CANTON_SYNCHRONIZER_ID || undefined,
    tokenSecretArn: env.CANTON_TOKEN_SECRET_ARN || undefined,
    staticToken: env.CANTON_TOKEN || undefined,
  };
}

/**
 * Ledger API bearer token. Production: a JWT kept in Secrets Manager (rotated by
 * the bank's IdP integration) and cached for 5 minutes. LocalNet: CANTON_TOKEN,
 * or nothing when the participant runs without auth.
 */
function tokenProvider(cfg: CantonEnv): TokenProvider | undefined {
  if (cfg.tokenSecretArn) {
    const sm = new SecretsManagerClient({});
    let cached: { value: string; at: number } | undefined;
    return async () => {
      if (cached && Date.now() - cached.at < 5 * 60_000) return cached.value;
      const res = await sm.send(new GetSecretValueCommand({ SecretId: cfg.tokenSecretArn }));
      const value = (res.SecretString || "").trim();
      cached = { value, at: Date.now() };
      return value || undefined;
    };
  }
  if (cfg.staticToken) return async () => cfg.staticToken;
  return undefined;
}

export function createCantonAdapter(cfg: CantonEnv = cantonEnv()): CantonAdapter {
  if (!cfg.ledgerUrl) throw new Error("CANTON_LEDGER_URL is not set");
  if (!cfg.issuerParty) throw new Error("CANTON_ISSUER_PARTY is not set");
  const ledger = new LedgerClient({
    baseUrl: cfg.ledgerUrl,
    userId: cfg.userId,
    token: tokenProvider(cfg),
    synchronizerId: cfg.synchronizerId,
  });
  return new CantonAdapter({
    ledger,
    packageName: cfg.packageName,
    issuerParty: cfg.issuerParty,
    symbol: cfg.symbol,
  });
}

const cache = new Map<ChainKind, ChainAdapter>();

/** Adapter for a chain, configured from the Lambda environment (cached per container). */
export function getAdapter(chain: ChainKind): ChainAdapter {
  let adapter = cache.get(chain);
  if (!adapter) {
    adapter = chain === CHAIN.CANTON ? createCantonAdapter() : new BesuAdapter(besuConfigFromEnv());
    cache.set(chain, adapter);
  }
  return adapter;
}
