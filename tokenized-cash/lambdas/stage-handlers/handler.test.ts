export {};
/**
 * EventBridge delivers at least once: a redelivered MINTED event must not
 * create a second CA→MX transfer.
 */
const store = new Map<string, any>();

jest.mock("../../lib/dynamo", () => ({
  putIdempotency: jest.fn(async (r: any) => {
    const key = `${r.pk}|${r.sk}`;
    if (store.has(key)) return false;
    store.set(key, r);
    return true;
  }),
  getIdempotency: jest.fn(async (k: string) => store.get(`${k}|IDEMPOTENCY`) ?? null),
  putInstruction: jest.fn(async (r: any) => {
    const key = `${r.pk}|${r.sk}`;
    if (store.has(key)) {
      const e: any = new Error("conditional");
      e.name = "ConditionalCheckFailedException";
      throw e;
    }
    store.set(key, r);
  }),
  getInstruction: jest.fn(async (id: string) => store.get(`${id}|INSTRUCTION`) ?? null),
  putAudit: jest.fn(async () => undefined),
  updateStatus: jest.fn(),
  getRedemptionPosting: jest.fn(),
  updateRedemptionPostingStatus: jest.fn(),
  getCollateralLock: jest.fn(),
  updateCollateralLockStatus: jest.fn(),
  queryLockedCollateral: jest.fn(async () => []),
  putReconciliation: jest.fn(),
}));

jest.mock("../../lib/kmsSigner", () => {
  const { Wallet } = jest.requireActual("ethers");
  const wallet = Wallet.createRandom();
  return {
    KmsSigner: jest.fn().mockImplementation(() => ({
      signDigest: async (digest: string) => {
        const sig = wallet.signingKey.sign(digest);
        return { signature: sig.serialized, signer: wallet.address, r: sig.r, s: sig.s, v: sig.v };
      },
    })),
  };
});

const ISSUER = "BankABC::1220" + "aa".repeat(32);
const CA = "AbcCA::1220" + "bb".repeat(32);
const MX = "AbcMX::1220" + "cc".repeat(32);

process.env.SETTLEMENT_CONTRACT = "0x00000000000000000000000000000000000000c0";
process.env.MX_WALLET = "0x00000000000000000000000000000000000000bb";
process.env.CANTON_ISSUER_PARTY = ISSUER;
process.env.CANTON_MX_PARTY = MX;

// eslint-disable-next-line @typescript-eslint/no-var-requires
const { handler } = require("./handler");

function mintedEvent(detail: Record<string, unknown>) {
  return { detail: { status: "MINTED", intent: 0, entity: "CA", amount: "100000000000000000000", ...detail } } as any;
}

function transfers(): any[] {
  return [...store.values()].filter((r) => r.sk === "INSTRUCTION" && r.intent === 1);
}

beforeEach(() => store.clear());

describe("stage handler: MINTED → transfer", () => {
  it("creates exactly one Besu transfer for a redelivered event", async () => {
    const ev = mintedEvent({
      instructionId: "0x" + "01".repeat(32),
      chain: "BESU",
      asset: "0x00000000000000000000000000000000000000aa",
      toParty: "0x00000000000000000000000000000000000000ca",
    });
    await handler(ev);
    await handler(ev);
    expect(transfers()).toHaveLength(1);
    expect(transfers()[0]).toMatchObject({ chain: "BESU", toParty: "0x00000000000000000000000000000000000000bB".toLowerCase().replace(/^0x/, "0x") });
  });

  it("creates exactly one Canton transfer to the MX party", async () => {
    const mintId = "0x" + "02".repeat(32);
    store.set(`${mintId}|INSTRUCTION`, { pk: mintId, sk: "INSTRUCTION", intent: 0, cantonToParty: CA, cantonAsset: "tCAD" });
    const ev = mintedEvent({ instructionId: mintId, chain: "CANTON", asset: "0x0", toParty: "0x0" });
    await handler(ev);
    await handler(ev);
    const t = transfers();
    expect(t).toHaveLength(1);
    expect(t[0]).toMatchObject({ chain: "CANTON", cantonFromParty: CA, cantonToParty: MX, cantonAsset: "tCAD" });
  });
});
