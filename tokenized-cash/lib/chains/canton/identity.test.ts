import { isAddress } from "ethers";
import {
  cantonInstrumentAddress,
  cantonPartyAddress,
  cantonVerifyingContract,
  fromDamlDecimal,
  isCantonPartyId,
  toDamlDecimal,
} from "./identity";

const PARTY = "BankABC::1220" + "ab".repeat(32);

describe("Canton identity mapping", () => {
  it("derives stable, checksummed, domain-separated addresses", () => {
    const a = cantonPartyAddress(PARTY);
    expect(isAddress(a)).toBe(true);
    expect(cantonPartyAddress(PARTY)).toBe(a);
    expect(cantonVerifyingContract(PARTY)).not.toBe(a);
    expect(cantonInstrumentAddress(PARTY, "tCAD")).not.toBe(cantonInstrumentAddress(PARTY, "tMXN"));
  });

  it("recognises Canton party ids", () => {
    expect(isCantonPartyId(PARTY)).toBe(true);
    expect(isCantonPartyId("0x0000000000000000000000000000000000000001")).toBe(false);
    expect(isCantonPartyId("no-namespace")).toBe(false);
  });
});

describe("Daml Decimal conversion", () => {
  it("converts 18-decimal integers to Numeric 10 and back", () => {
    expect(toDamlDecimal("100000000000000000000")).toBe("100.0");
    expect(toDamlDecimal("1500000000000000000")).toBe("1.5");
    expect(toDamlDecimal("100000000")).toBe("0.0000000001");
    expect(fromDamlDecimal("100.0")).toBe("100000000000000000000");
    expect(fromDamlDecimal("1.5")).toBe("1500000000000000000");
    expect(fromDamlDecimal("0.0000000001")).toBe("100000000");
  });

  it("rejects amounts Canton cannot represent exactly", () => {
    expect(() => toDamlDecimal("1")).toThrow(/decimal places/);
    expect(() => toDamlDecimal("0")).toThrow(/positive/);
  });
});
