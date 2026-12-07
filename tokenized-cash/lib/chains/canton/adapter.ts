import { CHAIN, INTENT } from "../../constants";
import { InstructionRecord } from "../../types";
import { Balance, ChainAdapter, SubmitResult, TokenInfo } from "../types";
import { CreatedEvent, LedgerApiError, LedgerClient, LedgerTransaction } from "./ledgerClient";
import { fromDamlDecimal, toDamlDecimal, TOKEN_DECIMALS } from "./identity";

export interface CantonAdapterConfig {
  ledger: LedgerClient;
  /** Daml package name of the DepositToken DAR (package-name template references). */
  packageName: string;
  /** Issuing bank party. Option B: hosted on the bank's own participant node. */
  issuerParty: string;
  /** Instrument symbol, e.g. "tCAD". */
  symbol: string;
}

/**
 * Canton Network path. Maps the three CSI intents onto choices of the
 * DepositToken Daml package (daml/deposit-token):
 *
 *   MINT_ONLY      -> Account_Credit      actAs [issuer]
 *   BURN_AND_MINT  -> Account_TransferTo  actAs [sender, recipient]   (atomic, intra-bank)
 *   BURN_ONLY      -> Account_Debit       actAs [owner]  readAs [issuer]
 *
 * Parties are node-hosted (design option B): the relayer's Ledger API user holds
 * actAs rights for the bank's parties and the JWT is the authorization. The
 * CSI's EIP-712 signature is kept on the instruction record as the bank's
 * off-ledger authorization and audit trail.
 *
 * Idempotency: commandId = instructionId (ledger-side deduplication), plus a
 * SettlementReceipt contract per instruction that the watcher and retries
 * check, standing in for Besu's executed(instructionId) mapping.
 */
export class CantonAdapter implements ChainAdapter {
  readonly chain = CHAIN.CANTON;

  constructor(private readonly config: CantonAdapterConfig) {}

  tid(module: "Core" | "Compliance", entity: string): string {
    return `#${this.config.packageName}:DepositToken.${module}:${entity}`;
  }

  async submit(instruction: InstructionRecord): Promise<SubmitResult> {
    const instructionId = instruction.pk;
    const existing = await this.findReceipt(instructionId);
    if (existing) return { chainRef: existing.contractId, alreadyExecuted: true };

    const amount = toDamlDecimal(instruction.amount);
    let tx: LedgerTransaction;
    try {
      switch (instruction.intent) {
        case INTENT.MINT_ONLY:
          tx = await this.mint(instructionId, requireParty(instruction.cantonToParty, "cantonToParty"), amount);
          break;
        case INTENT.BURN_AND_MINT:
          tx = await this.transfer(
            instructionId,
            requireParty(instruction.cantonFromParty, "cantonFromParty"),
            requireParty(instruction.cantonToParty, "cantonToParty"),
            amount
          );
          break;
        case INTENT.BURN_ONLY:
          tx = await this.burn(instructionId, requireParty(instruction.cantonFromParty, "cantonFromParty"), amount);
          break;
        default:
          throw new Error(`Unsupported intent ${instruction.intent}`);
      }
    } catch (err) {
      if (err instanceof LedgerApiError && err.isDuplicate) {
        const receipt = await this.findReceipt(instructionId);
        if (receipt) return { chainRef: receipt.contractId, alreadyExecuted: true };
      }
      throw err;
    }
    return { chainRef: tx.updateId };
  }

  private async mint(instructionId: string, owner: string, amount: string): Promise<LedgerTransaction> {
    const { issuerParty } = this.config;
    const [config, supply, account] = await Promise.all([
      this.issuerConfig(),
      this.supplyState(),
      this.account(issuerParty, owner),
    ]);
    return this.config.ledger.submitAndWait({
      commandId: instructionId,
      actAs: [issuerParty],
      commands: [
        {
          ExerciseCommand: {
            templateId: this.tid("Core", "Account"),
            contractId: account.contractId,
            choice: "Account_Credit",
            choiceArgument: { amount, supplyCid: supply.contractId, configCid: config.contractId, instructionId },
          },
        },
      ],
    });
  }

  private async transfer(instructionId: string, sender: string, recipient: string, amount: string): Promise<LedgerTransaction> {
    const { issuerParty } = this.config;
    const [senderAccount, recipientAccount, kyc, holdingCids] = await Promise.all([
      this.account(issuerParty, sender),
      this.account(issuerParty, recipient),
      this.kyc(recipient),
      this.selectHoldings(sender, amount),
    ]);
    return this.config.ledger.submitAndWait({
      commandId: instructionId,
      actAs: [sender, recipient],
      readAs: [issuerParty],
      commands: [
        {
          ExerciseCommand: {
            templateId: this.tid("Core", "Account"),
            contractId: senderAccount.contractId,
            choice: "Account_TransferTo",
            choiceArgument: {
              recipient,
              recipientAccountCid: recipientAccount.contractId,
              kycCid: kyc.contractId,
              holdingCids,
              amount,
              instructionId,
            },
          },
        },
      ],
    });
  }

  private async burn(instructionId: string, owner: string, amount: string): Promise<LedgerTransaction> {
    const { issuerParty } = this.config;
    const [config, supply, account, holdingCids] = await Promise.all([
      this.issuerConfig(),
      this.supplyState(),
      this.account(issuerParty, owner),
      this.selectHoldings(owner, amount),
    ]);
    return this.config.ledger.submitAndWait({
      commandId: instructionId,
      actAs: [owner],
      readAs: [issuerParty],
      commands: [
        {
          ExerciseCommand: {
            templateId: this.tid("Core", "Account"),
            contractId: account.contractId,
            choice: "Account_Debit",
            choiceArgument: { holdingCids, amount, supplyCid: supply.contractId, configCid: config.contractId, instructionId },
          },
        },
      ],
    });
  }

  async isExecuted(instructionId: string): Promise<boolean> {
    return (await this.findReceipt(instructionId)) !== undefined;
  }

  async tokenInfo(): Promise<TokenInfo> {
    const supply = await this.supplyState();
    const totalSupply: string = supply.createArgument.totalSupply;
    return {
      chain: this.chain,
      name: `${this.config.symbol} tokenized deposit (Canton)`,
      symbol: this.config.symbol,
      decimals: TOKEN_DECIMALS,
      totalSupply,
      totalSupplyRaw: fromDamlDecimal(totalSupply),
    };
  }

  async balanceOf(holder: string): Promise<Balance> {
    const holdings = await this.holdings(holder, false);
    const raw = holdings.reduce((acc, h) => acc + BigInt(fromDamlDecimal(h.createArgument.amount)), 0n);
    return { chain: this.chain, holder, balance: toDecimalString(raw), balanceRaw: raw.toString() };
  }

  async height(): Promise<string> {
    return String(await this.config.ledger.ledgerEnd());
  }

  // --- ledger lookups -------------------------------------------------------

  private async findReceipt(instructionId: string): Promise<CreatedEvent | undefined> {
    const receipts = await this.config.ledger.activeContracts(
      this.config.issuerParty,
      this.tid("Compliance", "SettlementReceipt")
    );
    return receipts.find((r) => r.createArgument?.instructionId === instructionId);
  }

  private async issuerConfig(): Promise<CreatedEvent> {
    return this.one("IssuerConfig", this.config.issuerParty, this.tid("Core", "IssuerConfig"), (c) =>
      c.issuer === this.config.issuerParty && c.symbol === this.config.symbol
    );
  }

  private async supplyState(): Promise<CreatedEvent> {
    return this.one("SupplyState", this.config.issuerParty, this.tid("Core", "SupplyState"), (c) =>
      c.issuer === this.config.issuerParty && c.symbol === this.config.symbol
    );
  }

  private async account(issuer: string, owner: string): Promise<CreatedEvent> {
    return this.one(`Account for ${owner}`, owner, this.tid("Core", "Account"), (c) =>
      c.issuer === issuer && c.owner === owner && c.symbol === this.config.symbol
    );
  }

  private async kyc(subject: string): Promise<CreatedEvent> {
    return this.one(`KycApproval for ${subject}`, subject, this.tid("Compliance", "KycApproval"), (c) =>
      c.issuer === this.config.issuerParty && c.subject === subject
    );
  }

  private async holdings(owner: string, unlockedOnly: boolean): Promise<CreatedEvent[]> {
    const all = await this.config.ledger.activeContracts(owner, this.tid("Core", "Holding"));
    return all.filter((h) => {
      const c = h.createArgument;
      return (
        c.issuer === this.config.issuerParty &&
        c.owner === owner &&
        c.symbol === this.config.symbol &&
        (!unlockedOnly || c.locker === c.owner)
      );
    });
  }

  /** Largest-first coin selection over unlocked holdings. */
  async selectHoldings(owner: string, amount: string): Promise<string[]> {
    const target = BigInt(fromDamlDecimal(amount));
    const candidates = (await this.holdings(owner, true))
      .map((h) => ({ cid: h.contractId, raw: BigInt(fromDamlDecimal(h.createArgument.amount)) }))
      .sort((a, b) => (a.raw === b.raw ? 0 : a.raw > b.raw ? -1 : 1));
    const picked: string[] = [];
    let total = 0n;
    for (const c of candidates) {
      if (total >= target) break;
      picked.push(c.cid);
      total += c.raw;
    }
    if (total < target) {
      throw new Error(`Insufficient unlocked balance for ${owner}: have ${toDecimalString(total)}, need ${amount}`);
    }
    return picked;
  }

  private async one(
    label: string,
    party: string,
    templateId: string,
    match: (args: any) => boolean
  ): Promise<CreatedEvent> {
    const found = (await this.config.ledger.activeContracts(party, templateId)).filter((c) => match(c.createArgument));
    if (found.length === 0) throw new Error(`${label} not found on ledger`);
    if (found.length > 1) throw new Error(`${label} is ambiguous: ${found.length} active contracts`);
    return found[0];
  }
}

function requireParty(value: string | undefined, field: string): string {
  if (!value) throw new Error(`Canton instruction is missing ${field}`);
  return value;
}

function toDecimalString(raw: bigint): string {
  const s = raw.toString().padStart(TOKEN_DECIMALS + 1, "0");
  const whole = s.slice(0, s.length - TOKEN_DECIMALS);
  const frac = s.slice(s.length - TOKEN_DECIMALS).replace(/0+$/, "");
  return frac ? `${whole}.${frac}` : whole;
}
