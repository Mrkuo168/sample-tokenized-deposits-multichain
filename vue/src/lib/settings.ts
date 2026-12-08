import { reactive } from 'vue';
import type { Settings } from './types';

const STORAGE_KEY = 'tokenized-cash-settings';
const CREDENTIAL_KEY = 'tokenized-cash-credential';

const env = import.meta.env;

const defaults: Settings = {
  apiBaseUrl: env.VITE_API_BASE_URL || '/api',
  authMode: (env.VITE_AUTH_MODE as Settings['authMode']) || 'bearer',
  tokenAddress: env.VITE_TOKEN_ADDRESS || '0x00000000000000000000000000000000000000aa',
  caWallet: env.VITE_CA_WALLET || '0x00000000000000000000000000000000000000ca',
  mxWallet: env.VITE_MX_WALLET || '0x00000000000000000000000000000000000000bb',
  caParty: env.VITE_CA_PARTY || '',
  mxParty: env.VITE_MX_PARTY || '',
};

function load(): Settings {
  try {
    const stored = JSON.parse(localStorage.getItem(STORAGE_KEY) || '{}');
    return { ...defaults, ...stored };
  } catch {
    return { ...defaults };
  }
}

/** Reactive settings shared by all pages. */
export const settings = reactive<Settings>(load());

export function saveSettings(next: Settings): void {
  Object.assign(settings, next);
  localStorage.setItem(STORAGE_KEY, JSON.stringify(settings));
}

/**
 * The credential (bearer token, or "user:password" in demo mode) lives in
 * sessionStorage only, so it is gone when the tab closes and never persisted.
 */
export function getCredential(): string {
  return sessionStorage.getItem(CREDENTIAL_KEY) || '';
}

export function setCredential(value: string): void {
  if (value) sessionStorage.setItem(CREDENTIAL_KEY, value);
  else sessionStorage.removeItem(CREDENTIAL_KEY);
}

export function authorizationHeader(mode: Settings['authMode'], credential: string): string | undefined {
  if (!credential) return undefined;
  if (mode === 'basic') return `Basic ${btoa(unescape(encodeURIComponent(credential)))}`;
  return `Bearer ${credential}`;
}
