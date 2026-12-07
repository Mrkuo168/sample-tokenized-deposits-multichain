import { ChainKind } from "../constants";
import { InstructionRecord } from "../types";

/** Result of handing a signed instruction to a ledger. */
export interface SubmitResult {
  /** Ledger proof of submission: Besu tx hash, or Canton updateId. */
  chainRef: string;
  /**
   * True when the ledger already shows this instruction as executed (a retry
   * after a successful submission). The relayer then records SUBMITTED instead
   * of FAILED, which fixes the "retry mis-marks a settled instruction" gap.
   */
  alreadyExecuted?: boolean;
}

export interface TokenInfo {
  chain: ChainKind;
  name: string;
  symbol: string;
  decimals: number;
  totalSupply: string; // human-readable units
  totalSupplyRaw: string; // smallest unit (18 decimals), stringified bigint
}

export interface Balance {
  chain: ChainKind;
  holder: string;
  balance: string;
  balanceRaw: string;
}

/**
 * One implementation per settlement ledger. The relayer, watcher and chain
 * reader Lambdas only talk to this interface, so the control plane never needs
 * to know which ledger an instruction settles on.
 */
export interface ChainAdapter {
  readonly chain: ChainKind;
  /** Submit a FUNDED instruction. Must be idempotent on `instruction.pk`. */
  submit(instruction: InstructionRecord): Promise<SubmitResult>;
  /** True once the ledger shows the instruction as settled. */
  isExecuted(instructionId: string): Promise<boolean>;
  tokenInfo(): Promise<TokenInfo>;
  balanceOf(holder: string): Promise<Balance>;
  /** Ledger height: Besu block number, or Canton ledger-end offset. */
  height(): Promise<string>;
}
