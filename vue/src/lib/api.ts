import { authorizationHeader, getCredential, settings } from './settings';
import type {
  BalanceInfo,
  Chain,
  FxRate,
  InstructionDetail,
  InstructionSummary,
  MintResponse,
  TokenInfo,
} from './types';

export class ApiError extends Error {
  constructor(message: string, readonly status: number) {
    super(message);
  }
}

async function apiFetch<T>(path: string, options: RequestInit = {}, query?: Record<string, string>): Promise<T> {
  const base = settings.apiBaseUrl.replace(/\/$/, '');
  if (!base) throw new Error('API settings not configured. Go to Settings.');
  const url = new URL(`${base}${path}`, window.location.origin);
  if (query) for (const [k, v] of Object.entries(query)) if (v) url.searchParams.set(k, v);

  const headers: Record<string, string> = { 'Content-Type': 'application/json' };
  const auth = authorizationHeader(settings.authMode, getCredential());
  if (auth) headers.Authorization = auth;

  const res = await fetch(url.toString(), { ...options, headers: { ...headers, ...(options.headers as object) } });
  const text = await res.text();
  let data: any = undefined;
  try {
    data = text ? JSON.parse(text) : undefined;
  } catch {
    /* non-JSON error page */
  }
  if (!res.ok) {
    const message =
      res.status === 401 ? 'Not signed in (check Settings → credentials)'
      : res.status === 403 ? 'Your role does not allow this action'
      : data?.error || `Request failed: ${res.status}`;
    throw new ApiError(message, res.status);
  }
  return data as T;
}

export interface MintBody {
  chain?: Chain;
  asset?: string;
  amount: string;
  toParty: string;
  reference?: string;
  entity?: string;
}

export interface RedeemBody {
  chain?: Chain;
  asset?: string;
  amount: string;
  fromParty: string;
  toParty: string;
  reference?: string;
}

export const api = {
  mint: (body: MintBody) => apiFetch<MintResponse>('/mint', { method: 'POST', body: JSON.stringify(body) }),
  redeem: (body: RedeemBody) => apiFetch<MintResponse>('/redeem', { method: 'POST', body: JSON.stringify(body) }),
  getFxRate: () => apiFetch<FxRate>('/fx/rate'),
  setFxRate: (rate: number, setBy: string) =>
    apiFetch<FxRate>('/fx/rate', { method: 'POST', body: JSON.stringify({ rate, setBy }) }),
  convertFx: (cadAmount: string) =>
    apiFetch<{ cadAmount: string; mxnAmount: string; rate: number; display: string }>('/fx/convert', {
      method: 'POST',
      body: JSON.stringify({ cadAmount }),
    }),
  getInstructions: (status?: string) =>
    apiFetch<{ instructions: InstructionSummary[]; count: number }>('/instructions', {}, status ? { status } : undefined),
  getInstruction: (id: string) => apiFetch<InstructionDetail>(`/instructions/${encodeURIComponent(id)}`),
  tokenInfo: (chain: Chain) => apiFetch<TokenInfo>('/chain/token', {}, { chain }),
  balance: (chain: Chain, address: string) => apiFetch<BalanceInfo>('/chain/balance', {}, { chain, address }),
  isExecuted: (chain: Chain, instructionId: string) =>
    apiFetch<{ executed: boolean }>('/chain/executed', {}, { chain, instructionId }).then((r) => r.executed),
  blockNumber: (chain: Chain) =>
    apiFetch<{ blockNumber: number }>('/chain/block', {}, { chain }).then((r) => r.blockNumber),
};
