import { JsonRpcProvider, Contract, formatUnits } from "ethers";
import { KmsTransactionSigner } from "../kmsSigner";
import { CHAIN } from "../constants";
import { InstructionRecord } from "../types";
import { Balance, ChainAdapter, SubmitResult, TokenInfo } from "./types";

const SETTLEMENT_ABI = [
  "function settle(((" +
    "bytes32 instructionId,bytes32 messageDigest,address asset,uint256 amount," +
    "address fromParty,address toParty,uint64 valueTime,uint64 createdAt," +
    "uint64 expiry,uint8 intent,uint256 chainId,bytes32 nonce" +
    ") instruction, bytes signature) report) external",
  "function executed(bytes32) view returns (bool)",
];

const TOKEN_ABI = [
  "function name() view returns (string)",
  "function symbol() view returns (string)",
  "function decimals() view returns (uint8)",
  "function totalSupply() view returns (uint256)",
  "function balanceOf(address) view returns (uint256)",
];

export interface BesuAdapterConfig {
  rpcUrl: string;
  settlementContract: string;
  tokenAddress?: string;
  relayerKmsKeyId?: string; // only needed by the relayer
}

export function besuConfigFromEnv(env: NodeJS.ProcessEnv = process.env): BesuAdapterConfig {
  return {
    rpcUrl: env.BESU_RPC_URL!,
    settlementContract: env.SETTLEMENT_CONTRACT!,
    tokenAddress: env.TOKEN_ADDRESS,
    relayerKmsKeyId: env.KMS_KEY_ID_RELAYER,
  };
}

/** Hyperledger Besu: the original AWS sample path, unchanged on-chain. */
export class BesuAdapter implements ChainAdapter {
  readonly chain = CHAIN.BESU;
  private provider: JsonRpcProvider;
  private reader: Contract;
  private writer?: Contract;

  constructor(private readonly config: BesuAdapterConfig) {
    this.provider = new JsonRpcProvider(config.rpcUrl);
    this.reader = new Contract(config.settlementContract, SETTLEMENT_ABI, this.provider);
  }

  private getWriter(): Contract {
    if (!this.writer) {
      if (!this.config.relayerKmsKeyId) throw new Error("KMS_KEY_ID_RELAYER is not set");
      const signer = new KmsTransactionSigner(this.config.relayerKmsKeyId, this.provider);
      this.writer = new Contract(this.config.settlementContract, SETTLEMENT_ABI, signer);
    }
    return this.writer;
  }

  async submit(instruction: InstructionRecord): Promise<SubmitResult> {
    if (await this.isExecuted(instruction.pk)) {
      return { chainRef: instruction.txHash || instruction.chainRef || "already-executed", alreadyExecuted: true };
    }

    const report = {
      instruction: {
        instructionId: instruction.pk,
        messageDigest: instruction.messageDigest,
        asset: instruction.asset,
        amount: BigInt(instruction.amount),
        fromParty: instruction.fromParty,
        toParty: instruction.toParty,
        valueTime: instruction.valueTime,
        createdAt: instruction.createdAt,
        expiry: instruction.expiry,
        intent: instruction.intent,
        chainId: instruction.chainId,
        nonce: instruction.nonce,
      },
      signature: instruction.signature,
    };

    const tx = await this.getWriter().settle(report, { type: 0, gasPrice: 0, gasLimit: 2_000_000 });
    const receipt = await tx.wait();
    return { chainRef: receipt.hash };
  }

  async isExecuted(instructionId: string): Promise<boolean> {
    return this.reader.executed(instructionId);
  }

  private token(): Contract {
    if (!this.config.tokenAddress) throw new Error("TOKEN_ADDRESS is not set");
    return new Contract(this.config.tokenAddress, TOKEN_ABI, this.provider);
  }

  async tokenInfo(): Promise<TokenInfo> {
    const token = this.token();
    const [name, symbol, decimals, totalSupply] = await Promise.all([
      token.name(),
      token.symbol(),
      token.decimals(),
      token.totalSupply(),
    ]);
    return {
      chain: this.chain,
      name,
      symbol,
      decimals: Number(decimals),
      totalSupply: formatUnits(totalSupply, decimals),
      totalSupplyRaw: totalSupply.toString(),
    };
  }

  async balanceOf(holder: string): Promise<Balance> {
    const token = this.token();
    const [balance, decimals] = await Promise.all([token.balanceOf(holder), token.decimals()]);
    return { chain: this.chain, holder, balance: formatUnits(balance, decimals), balanceRaw: balance.toString() };
  }

  async height(): Promise<string> {
    return String(await this.provider.getBlockNumber());
  }
}
