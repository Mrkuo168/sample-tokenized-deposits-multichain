import { Wallet } from "ethers";
import { CHAIN, INTENT } from "../../constants";
import { prepareInstruction, signInstruction } from "../../instruction";
import { KmsSigner } from "../../kmsSigner";
import { InstructionRecord } from "../../types";
import { verifyCantonInstruction } from "./verify";

const ISSUER = "BankABC::1220" + "aa".repeat(32);
const CA = "AbcCA::1220" + "bb".repeat(32);
const MX = "AbcMX::1220" + "cc".repeat(32);
const env = { CANTON_ISSUER_PARTY: ISSUER } as NodeJS.ProcessEnv;

function fakeSigner(wallet: Wallet): KmsSigner {
  return {
    signDigest: async (digest: string) => {
      const sig = wallet.signingKey.sign(digest);
      return { signature: sig.serialized, signer: wallet.address, r: sig.r, s: sig.s, v: sig.v };
    },
  } as unknown as KmsSigner;
}

const bank = new Wallet(Wallet.createRandom().privateKey);
const attacker = new Wallet(Wallet.createRandom().privateKey);

async function signed(wallet: Wallet = bank): Promise<InstructionRecord> {
  const prepared = prepareInstruction(
    {
      chain: CHAIN.CANTON,
      intent: INTENT.BURN_AND_MINT,
      entity: "CA",
      amount: 5n * 10n ** 18n,
      fromParty: CA,
      toParty: MX,
      messageDigest: "0x" + "12".repeat(32),
      nonce: "0x" + "34".repeat(32),
      idempotencyKey: "k",
    },
    env
  );
  return signInstruction(prepared, fakeSigner(wallet));
}

describe("verifyCantonInstruction", () => {
  it("accepts a CSI signed by a bank key", async () => {
    const rec = await signed();
    expect(() => verifyCantonInstruction(rec, [bank.address], env)).not.toThrow();
  });

  it("rejects a CSI signed by any other key", async () => {
    const rec = await signed(attacker);
    expect(() => verifyCantonInstruction(rec, [bank.address], env)).toThrow(/not an authorized bank key/);
  });

  it("rejects an unsigned record", async () => {
    const rec = { ...(await signed()), signature: undefined };
    expect(() => verifyCantonInstruction(rec, [bank.address], env)).toThrow(/not signed/);
  });

  it("rejects an edited amount", async () => {
    const rec = { ...(await signed()), amount: (500n * 10n ** 18n).toString() };
    expect(() => verifyCantonInstruction(rec, [bank.address], env)).toThrow(/instructionId does not match/);
  });

  it("rejects a swapped Canton recipient party", async () => {
    const rec = { ...(await signed()), cantonToParty: "Mallory::1220" + "dd".repeat(32) };
    expect(() => verifyCantonInstruction(rec, [bank.address], env)).toThrow(/cantonToParty/);
  });

  it("rejects an expired CSI", async () => {
    const rec = await signed();
    expect(() => verifyCantonInstruction(rec, [bank.address], env, Number(rec.expiry) + 1)).toThrow(/expired/);
  });
});
