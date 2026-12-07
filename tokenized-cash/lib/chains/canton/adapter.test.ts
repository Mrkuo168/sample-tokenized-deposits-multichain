import { CantonAdapter } from "./adapter";
import { LedgerClient } from "./ledgerClient";
import { INTENT, LIFECYCLE_STATUS } from "../../constants";
import { InstructionRecord } from "../../types";

const ISSUER = "BankABC::1220" + "aa".repeat(32);
const CA = "AbcCA::1220" + "bb".repeat(32);
const MX = "AbcMX::1220" + "cc".repeat(32);
const PKG = "deposit-token";

type Contract = { contractId: string; templateId: string; createArgument: any; signatories: string[] };

/** In-memory fake of the JSON Ledger API endpoints the adapter uses. */
function fakeLedger(contracts: Contract[]) {
  const submissions: any[] = [];
  const fetchImpl = (async (url: string, init: any) => {
    const path = new URL(url).pathname;
    const body = init.body ? JSON.parse(init.body) : undefined;
    const ok = (json: unknown) => ({ ok: true, status: 200, text: async () => JSON.stringify(json) });
    if (path === "/v2/state/ledger-end") return ok({ offset: 42 });
    if (path === "/v2/state/active-contracts") {
      const [party] = Object.keys(body.eventFormat.filtersByParty);
      const tid = body.eventFormat.filtersByParty[party].cumulative[0].identifierFilter.TemplateFilter.value.templateId;
      return ok(
        contracts
          .filter((c) => c.templateId === tid)
          .map((c) => ({ contractEntry: { JsActiveContract: { createdEvent: c } } }))
      );
    }
    if (path === "/v2/commands/submit-and-wait-for-transaction") {
      submissions.push(body.commands);
      return ok({ transaction: { updateId: "upd-1", offset: 43, events: [] } });
    }
    return { ok: false, status: 404, text: async () => "not found" };
  }) as unknown as typeof fetch;

  const ledger = new LedgerClient({ baseUrl: "http://ledger:7575", userId: "relayer", fetchImpl });
  return { ledger, submissions };
}

const tid = (m: string, e: string) => `#${PKG}:DepositToken.${m}:${e}`;

function baseContracts(): Contract[] {
  return [
    { contractId: "cfg", templateId: tid("Core", "IssuerConfig"), signatories: [ISSUER], createArgument: { issuer: ISSUER, symbol: "tCAD" } },
    { contractId: "sup", templateId: tid("Core", "SupplyState"), signatories: [ISSUER], createArgument: { issuer: ISSUER, symbol: "tCAD", totalSupply: "150.0" } },
    { contractId: "acc-ca", templateId: tid("Core", "Account"), signatories: [ISSUER, CA], createArgument: { issuer: ISSUER, owner: CA, symbol: "tCAD" } },
    { contractId: "acc-mx", templateId: tid("Core", "Account"), signatories: [ISSUER, MX], createArgument: { issuer: ISSUER, owner: MX, symbol: "tCAD" } },
    { contractId: "kyc-mx", templateId: tid("Compliance", "KycApproval"), signatories: [ISSUER], createArgument: { issuer: ISSUER, subject: MX } },
    { contractId: "h1", templateId: tid("Core", "Holding"), signatories: [ISSUER, CA], createArgument: { issuer: ISSUER, owner: CA, symbol: "tCAD", amount: "40.0", locker: CA } },
    { contractId: "h2", templateId: tid("Core", "Holding"), signatories: [ISSUER, CA], createArgument: { issuer: ISSUER, owner: CA, symbol: "tCAD", amount: "100.0", locker: CA } },
    { contractId: "h3-frozen", templateId: tid("Core", "Holding"), signatories: [ISSUER, CA], createArgument: { issuer: ISSUER, owner: CA, symbol: "tCAD", amount: "500.0", locker: ISSUER } },
    { contractId: "h4", templateId: tid("Core", "Holding"), signatories: [ISSUER, CA], createArgument: { issuer: ISSUER, owner: CA, symbol: "tCAD", amount: "10.0", locker: CA } },
  ];
}

function instruction(intent: number, overrides: Partial<InstructionRecord>): InstructionRecord {
  return {
    pk: "0x" + "11".repeat(32),
    sk: "INSTRUCTION",
    status: LIFECYCLE_STATUS.FUNDED,
    chain: "CANTON",
    entity: "CA",
    intent,
    asset: "0x0",
    amount: "120000000000000000000", // 120 tokens
    fromParty: "0x0",
    toParty: "0x0",
    valueTime: 0,
    createdAt: 0,
    expiry: 0,
    chainId: 0,
    nonce: "0x0",
    messageDigest: "0x0",
    idempotencyKey: "k",
    updatedAt: 0,
    createdTimestamp: 0,
    gsiStatus: "STATUS#FUNDED",
    ...overrides,
  };
}

function adapterWith(contracts: Contract[]) {
  const { ledger, submissions } = fakeLedger(contracts);
  const adapter = new CantonAdapter({ ledger, packageName: PKG, issuerParty: ISSUER, symbol: "tCAD" });
  return { adapter, submissions };
}

describe("CantonAdapter", () => {
  it("maps MINT_ONLY to Account_Credit as the issuer, commandId = instructionId", async () => {
    const { adapter, submissions } = adapterWith(baseContracts());
    const res = await adapter.submit(instruction(INTENT.MINT_ONLY, { cantonToParty: CA }));
    expect(res).toEqual({ chainRef: "upd-1" });
    const cmd = submissions[0];
    expect(cmd.commandId).toBe("0x" + "11".repeat(32));
    expect(cmd.actAs).toEqual([ISSUER]);
    expect(cmd.commands[0].ExerciseCommand).toMatchObject({
      templateId: tid("Core", "Account"),
      contractId: "acc-ca",
      choice: "Account_Credit",
      choiceArgument: { amount: "120.0", supplyCid: "sup", configCid: "cfg" },
    });
  });

  it("maps BURN_AND_MINT to an atomic Account_TransferTo, skipping frozen holdings", async () => {
    const { adapter, submissions } = adapterWith(baseContracts());
    await adapter.submit(instruction(INTENT.BURN_AND_MINT, { cantonFromParty: CA, cantonToParty: MX }));
    const cmd = submissions[0];
    expect(cmd.actAs).toEqual([CA, MX]);
    expect(cmd.readAs).toEqual([ISSUER]);
    const ex = cmd.commands[0].ExerciseCommand;
    expect(ex.choice).toBe("Account_TransferTo");
    expect(ex.contractId).toBe("acc-ca");
    expect(ex.choiceArgument).toMatchObject({ recipient: MX, recipientAccountCid: "acc-mx", kycCid: "kyc-mx", amount: "120.0" });
    // largest-first over unlocked holdings: 100 + 40 >= 120
    expect(ex.choiceArgument.holdingCids).toEqual(["h2", "h1"]);
  });

  it("maps BURN_ONLY to Account_Debit as the owner with issuer read access", async () => {
    const { adapter, submissions } = adapterWith(baseContracts());
    await adapter.submit(instruction(INTENT.BURN_ONLY, { cantonFromParty: CA, amount: "5000000000000000000" }));
    const cmd = submissions[0];
    expect(cmd.actAs).toEqual([CA]);
    expect(cmd.readAs).toEqual([ISSUER]);
    expect(cmd.commands[0].ExerciseCommand.choice).toBe("Account_Debit");
    expect(cmd.commands[0].ExerciseCommand.choiceArgument.holdingCids).toEqual(["h2"]);
  });

  it("fails when unlocked balance is insufficient", async () => {
    const { adapter } = adapterWith(baseContracts());
    await expect(
      adapter.submit(instruction(INTENT.BURN_ONLY, { cantonFromParty: CA, amount: "200000000000000000000" }))
    ).rejects.toThrow(/Insufficient unlocked balance/);
  });

  it("treats an existing SettlementReceipt as already executed and does not resubmit", async () => {
    const contracts = baseContracts();
    contracts.push({
      contractId: "rcpt",
      templateId: tid("Compliance", "SettlementReceipt"),
      signatories: [ISSUER],
      createArgument: { issuer: ISSUER, instructionId: "0x" + "11".repeat(32) },
    });
    const { adapter, submissions } = adapterWith(contracts);
    const res = await adapter.submit(instruction(INTENT.MINT_ONLY, { cantonToParty: CA }));
    expect(res).toEqual({ chainRef: "rcpt", alreadyExecuted: true });
    expect(submissions).toHaveLength(0);
    expect(await adapter.isExecuted("0x" + "11".repeat(32))).toBe(true);
    expect(await adapter.isExecuted("0x" + "22".repeat(32))).toBe(false);
  });

  it("reads balances and supply in 18-decimal raw units", async () => {
    const { adapter } = adapterWith(baseContracts());
    const bal = await adapter.balanceOf(CA);
    expect(bal.balanceRaw).toBe("650000000000000000000"); // includes the frozen holding
    const info = await adapter.tokenInfo();
    expect(info.totalSupplyRaw).toBe("150000000000000000000");
    expect(await adapter.height()).toBe("42");
  });
});
