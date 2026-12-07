import { keccak256, toUtf8Bytes, getAddress } from "ethers";

/**
 * Canton identifiers are not EVM addresses, but the Canonical Settlement
 * Instruction (CSI) is an EIP-712 struct with address-typed fields. To sign one
 * envelope format for both ledgers, Canton values are mapped into the address
 * space with a domain-separated keccak256. The original Canton values travel
 * alongside in the instruction record (cantonFromParty, cantonToParty,
 * cantonAsset) and are what the Canton relayer actually submits.
 */
export function cantonPartyAddress(partyId: string): string {
  return toAddress(keccak256(toUtf8Bytes("CANTON_PARTY_V1:" + partyId)));
}

export function cantonInstrumentAddress(issuerParty: string, symbol: string): string {
  return toAddress(keccak256(toUtf8Bytes(`CANTON_INSTRUMENT_V1:${issuerParty}:${symbol}`)));
}

/** EIP-712 verifyingContract for Canton CSIs: bound to the issuing bank's party. */
export function cantonVerifyingContract(issuerParty: string): string {
  return toAddress(keccak256(toUtf8Bytes("CANTON_VERIFIER_V1:" + issuerParty)));
}

function toAddress(hash: string): string {
  return getAddress("0x" + hash.slice(-40));
}

/** Canton party ids look like `hint::1220<64 hex>`. */
const PARTY_ID = /^[A-Za-z0-9_\-.]{1,185}::[0-9a-fA-F]{8,}$/;

export function isCantonPartyId(value: string): boolean {
  return PARTY_ID.test(value);
}

/**
 * Daml `Decimal` is Numeric 10 (10 fractional digits). Token amounts in the
 * platform are 18-decimal integers (same unit as tCAD on Besu). Conversion
 * refuses amounts that would lose precision rather than silently rounding.
 */
export const TOKEN_DECIMALS = 18;
export const DAML_SCALE = 10;

export function toDamlDecimal(raw: string | bigint, tokenDecimals = TOKEN_DECIMALS): string {
  const value = BigInt(raw);
  if (value <= 0n) throw new Error("amount must be positive");
  const drop = tokenDecimals - DAML_SCALE;
  if (drop > 0) {
    const unit = 10n ** BigInt(drop);
    if (value % unit !== 0n) {
      throw new Error(`amount ${raw} has more than ${DAML_SCALE} decimal places and cannot be represented on Canton`);
    }
  }
  const s = value.toString().padStart(tokenDecimals + 1, "0");
  const whole = s.slice(0, s.length - tokenDecimals);
  const frac = s.slice(s.length - tokenDecimals).replace(/0+$/, "");
  return `${whole}.${frac || "0"}`;
}

export function fromDamlDecimal(decimal: string, tokenDecimals = TOKEN_DECIMALS): string {
  const negative = decimal.startsWith("-");
  const [whole, frac = ""] = (negative ? decimal.slice(1) : decimal).split(".");
  if (frac.length > tokenDecimals) throw new Error(`too many decimals: ${decimal}`);
  const raw = BigInt((whole || "0") + frac.padEnd(tokenDecimals, "0"));
  return (negative ? -raw : raw).toString();
}
