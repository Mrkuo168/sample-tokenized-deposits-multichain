/** 18-decimal smallest units -> human string with thousands separators (as the React UI). */
export function formatAmount(raw: string | undefined | null): string {
  if (raw === undefined || raw === null || raw === '') return '0';
  try {
    const s = BigInt(raw).toString();
    if (s.length <= 18) {
      const frac = s.padStart(18, '0').replace(/0+$/, '');
      return frac ? `0.${frac}` : '0';
    }
    const whole = s.slice(0, s.length - 18);
    const frac = s.slice(s.length - 18).replace(/0+$/, '');
    const grouped = BigInt(whole).toLocaleString('en-US');
    return frac ? `${grouped}.${frac}` : grouped;
  } catch {
    return String(raw);
  }
}

/** Human decimal ("1.5") -> 18-decimal smallest units string; throws on bad input. */
export function parseUnits(value: string, decimals = 18): string {
  const text = value.trim();
  if (!/^\d+(\.\d+)?$/.test(text)) throw new Error('Enter a positive number');
  const [whole, frac = ''] = text.split('.');
  if (frac.length > decimals) throw new Error(`At most ${decimals} decimal places`);
  const raw = BigInt(whole + frac.padEnd(decimals, '0'));
  if (raw <= 0n) throw new Error('Amount must be greater than zero');
  return raw.toString();
}

export function formatTime(ts: number | null | undefined): string {
  if (!ts) return '---';
  return new Date(ts > 1e12 ? ts : ts * 1000).toLocaleString();
}

export function shortenAddr(addr: string | null | undefined): string {
  if (!addr || addr.length < 12) return addr || '';
  return `${addr.slice(0, 6)}...${addr.slice(-4)}`;
}

/** Display a scaled FX rate (14045 -> "14.045"). */
export function fxDisplay(rate: number): string {
  return (rate / 1000).toFixed(3);
}
