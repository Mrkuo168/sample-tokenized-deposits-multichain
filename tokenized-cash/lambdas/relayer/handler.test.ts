export {};
const updates: Array<[string, string, any]> = [];

jest.mock("../../lib/dynamo", () => ({
  updateStatus: jest.fn(async (id: string, status: string, extra: any) => {
    updates.push([id, status, extra]);
  }),
  putAudit: jest.fn(async () => undefined),
}));

const adapter = { submit: jest.fn(), isExecuted: jest.fn() };
jest.mock("../../lib/chains", () => ({ getAdapter: () => adapter }));
const verify = jest.fn();
jest.mock("../../lib/chains/canton/verify", () => ({
  cantonAllowedSigners: async () => ["0x1"],
  verifyCantonInstruction: (...args: unknown[]) => verify(...args),
}));

process.env.CHAIN = "CANTON";
// eslint-disable-next-line @typescript-eslint/no-var-requires
const { handler } = require("./handler");

function streamEvent(chain: string) {
  return {
    Records: [
      {
        eventName: "INSERT",
        dynamodb: {
          NewImage: {
            pk: { S: "0xabc" },
            sk: { S: "INSTRUCTION" },
            status: { S: "FUNDED" },
            chain: { S: chain },
            intent: { N: "0" },
            amount: { S: "1000000000000000000" },
          },
        },
      },
    ],
  } as any;
}

beforeEach(() => {
  updates.length = 0;
  adapter.submit.mockReset();
  adapter.isExecuted.mockReset();
  verify.mockReset();
});

describe("relayer", () => {
  it("records SUBMITTED with the ledger reference", async () => {
    adapter.submit.mockResolvedValue({ chainRef: "upd-1" });
    await handler(streamEvent("CANTON"));
    expect(updates).toEqual([["0xabc", "SUBMITTED", { chainRef: "upd-1", txHash: "upd-1" }]]);
  });

  it("does not mark FAILED when the ledger settled despite an error (e.g. timeout)", async () => {
    adapter.submit.mockRejectedValue(new Error("The operation was aborted due to timeout"));
    adapter.isExecuted.mockResolvedValue(true);
    await handler(streamEvent("CANTON"));
    expect(updates.map((u) => u[1])).toEqual(["SUBMITTED"]);
  });

  it("marks FAILED when the ledger has not settled it", async () => {
    adapter.submit.mockRejectedValue(new Error("Insufficient unlocked balance"));
    adapter.isExecuted.mockResolvedValue(false);
    await handler(streamEvent("CANTON"));
    expect(updates.map((u) => u[1])).toEqual(["FAILED"]);
  });

  it("refuses a Canton instruction whose signature does not verify", async () => {
    verify.mockImplementation(() => {
      throw new Error("CSI signer 0xdead is not an authorized bank key");
    });
    adapter.isExecuted.mockResolvedValue(false);
    await handler(streamEvent("CANTON"));
    expect(adapter.submit).not.toHaveBeenCalled();
    expect(updates.map((u) => u[1])).toEqual(["FAILED"]);
  });

  it("ignores instructions for another chain", async () => {
    await handler(streamEvent("BESU"));
    expect(adapter.submit).not.toHaveBeenCalled();
    expect(updates).toHaveLength(0);
  });
});
