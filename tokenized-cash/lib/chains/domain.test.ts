import { CANTON_CHAIN_ID, CHAIN, CHAIN_ID } from "../constants";
import { resolveRefs, signingDomain } from "./domain";
import { cantonPartyAddress } from "./canton/identity";

const ISSUER = "BankABC::1220" + "aa".repeat(32);
const CA = "AbcCA::1220" + "bb".repeat(32);
const env = {
  SETTLEMENT_CONTRACT: "0x00000000000000000000000000000000000000c0",
  CANTON_ISSUER_PARTY: ISSUER,
  CANTON_SYMBOL: "tCAD",
} as NodeJS.ProcessEnv;

describe("signing domains", () => {
  it("keeps Besu and Canton CSIs in separate EIP-712 domains", () => {
    const besu = signingDomain(CHAIN.BESU, env);
    const canton = signingDomain(CHAIN.CANTON, env);
    expect(besu.chainId).toBe(CHAIN_ID);
    expect(canton.chainId).toBe(CANTON_CHAIN_ID);
    expect(canton.verifyingContract).not.toBe(besu.verifyingContract);
  });
});

describe("resolveRefs", () => {
  it("passes Besu addresses through", () => {
    const r = resolveRefs(CHAIN.BESU, { asset: "0xA", toParty: "0xB" }, env);
    expect(r).toEqual({ asset: "0xA", fromParty: "0x" + "00".repeat(20), toParty: "0xB" });
  });

  it("maps Canton parties into the CSI and keeps native ids", () => {
    const r = resolveRefs(CHAIN.CANTON, { toParty: CA }, env);
    expect(r.toParty).toBe(cantonPartyAddress(CA));
    expect(r.cantonToParty).toBe(CA);
    expect(r.cantonAsset).toBe("tCAD");
  });

  it("rejects non-party ids and unknown instruments on Canton", () => {
    expect(() => resolveRefs(CHAIN.CANTON, { toParty: "0xB" }, env)).toThrow(/not a Canton party id/);
    expect(() => resolveRefs(CHAIN.CANTON, { asset: "tUSD", toParty: CA }, env)).toThrow(/Unknown Canton instrument/);
  });
});
