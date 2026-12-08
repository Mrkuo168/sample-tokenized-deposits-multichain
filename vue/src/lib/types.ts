export type Intent = 'MINT_ONLY' | 'BURN_AND_MINT' | 'BURN_ONLY';
export type Status = 'FUNDED' | 'SUBMITTED' | 'MINTED' | 'TRANSFERRED' | 'BURNED' | 'FAILED';
export type Entity = 'CA' | 'MX';
export type Chain = 'BESU' | 'CANTON';

export interface MintResponse {
  instructionId: string;
  chain: Chain;
  status: Status;
  signer: string;
  mxnAmount?: string;
}

export interface FxRate {
  rate: number;
  display: string;
  effectiveAt: number;
  setBy: string;
}

/** Non-secret settings, kept in localStorage. */
export interface Settings {
  apiBaseUrl: string;
  authMode: 'bearer' | 'basic';
  tokenAddress: string;
  caWallet: string;
  mxWallet: string;
  caParty: string;
  mxParty: string;
}

export interface InstructionSummary {
  instructionId: string;
  chain: Chain;
  status: Status;
  entity: Entity;
  intent: number;
  asset: string;
  amount: string;
  fromParty: string;
  toParty: string;
  reference?: string;
  txHash?: string;
  createdTimestamp: number;
  updatedAt: number;
}

export interface AuditEntry {
  id: number;
  event: string;
  status: string;
  timestamp: number;
  actor: string;
  detail: string;
  txHash?: string;
  before?: string | null;
  after?: string | null;
  hash: string;
}

export interface CollateralInfo {
  status: 'LOCKED' | 'RELEASED' | 'FAILED';
  currency: string;
  cadAmount: string;
  accountRef: string;
  lockedAt: number;
  releasedAt?: number | null;
  updatedAt: number;
}

export interface RedemptionInfo {
  status: 'PENDING' | 'POSTED' | 'FAILED';
  cadAmount: string;
  fxRate: number;
  fxSource: string;
  mxnAmount: string;
  beneficiary: string;
  createdAt: number;
  postedAt?: number | null;
}

export interface ReconciliationInfo {
  status: 'MATCHED' | 'MISMATCH';
  burnAmount: string;
  collateralReleased: string;
  mxnPosted: string;
  fxRate: number;
  burnTxHash?: string;
  mintInstructionId?: string;
  collateralAccountRef?: string;
  reconciledAt: number;
}

export interface InstructionDetail extends InstructionSummary {
  valueTime: number;
  createdAt: number;
  expiry: number;
  chainId: number;
  signer?: string;
  cantonToParty?: string | null;
  cantonFromParty?: string | null;
  failureReason?: string | null;
  collateral?: CollateralInfo | null;
  redemption?: RedemptionInfo | null;
  reconciliation?: ReconciliationInfo | null;
  audit: AuditEntry[];
}

export interface TokenInfo {
  chain: Chain;
  name: string;
  symbol: string;
  decimals: number;
  totalSupply: string;
  totalSupplyRaw: string;
}

export interface BalanceInfo {
  chain: Chain;
  address: string;
  balance: string;
  balanceRaw: string;
}

export const INTENT_NAMES: Record<number, Intent> = {
  0: 'MINT_ONLY',
  1: 'BURN_AND_MINT',
  2: 'BURN_ONLY',
};

export const STATUS_COLORS: Record<string, string> = {
  FUNDED: 'bg-blue-100 text-blue-800',
  SUBMITTED: 'bg-yellow-100 text-yellow-800',
  MINTED: 'bg-green-100 text-green-800',
  TRANSFERRED: 'bg-purple-100 text-purple-800',
  BURNED: 'bg-orange-100 text-orange-800',
  FAILED: 'bg-red-100 text-red-800',
};
