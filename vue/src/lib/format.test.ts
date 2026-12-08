import { describe, expect, it } from 'vitest';
import { formatAmount, fxDisplay, parseUnits, shortenAddr } from './format';

describe('format', () => {
  it('formats 18-decimal amounts like the React UI', () => {
    expect(formatAmount('100000000000000000000')).toBe('100');
    expect(formatAmount('1500000000000000000')).toBe('1.5');
    expect(formatAmount('1234567000000000000000000')).toBe('1,234,567');
    expect(formatAmount('100000000')).toBe('0.0000000001');
    expect(formatAmount('0')).toBe('0');
  });

  it('parses human amounts into smallest units without floating point', () => {
    expect(parseUnits('100')).toBe('100000000000000000000');
    expect(parseUnits('0.1')).toBe('100000000000000000');
    expect(parseUnits('123456789.123456789')).toBe('123456789123456789000000000');
    expect(() => parseUnits('-1')).toThrow();
    expect(() => parseUnits('0')).toThrow();
    expect(() => parseUnits('1e3')).toThrow();
  });

  it('shortens addresses and displays FX', () => {
    expect(shortenAddr('0x00000000000000000000000000000000000000bb')).toBe('0x0000...00bb');
    expect(fxDisplay(14045)).toBe('14.045');
  });
});
