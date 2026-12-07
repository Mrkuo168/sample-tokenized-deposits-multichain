import { Wallet, recoverAddress } from "ethers";
import { CANTON_CHAIN_ID, CHAIN, INTENT } from "./constants";
import { prepareInstruction, signInstruction } from "./instruction";
import { deriveInstructionId } from "./csi";
import { KmsSigner } from "./kmsSigner";

const ISSUER = "BankABC::1220" + "aa".repeat(32);
const CA = "AbcCA::1220" + "bb".repeat(32);
const env = {
  SETTLEMENT_CONTRACT: "0x00000000000000000000000000000000000000c0",
  CANTON_ISSUER_PARTY: ISSUER,
} as NodeJS.ProcessEnv;

/** Local secp256k1 key standing in for the KMS signer. */
function fakeSigner(wallet: Wallet): KmsSigner {
  return {
    signDigest: async (digest: string) => {
      const sig = wallet.signingKey.sign(digest);
      return { signature: sig.serialized, signer: wallet.address, r: sig.r, s: sig.s, v: sig.v };
    },
  } as unknown as KmsSigner;
}

describe("prepareInstruction", () => {
  const base = {
    intent: INTENT.MINT_ONLY,
    entity: "CA",
    amount: 10n ** 20n,
    messageDigest: "0x" + "12".repeat(32),
    nonce: "0x" + "34".repeat(32),
    idempotencyKey: "k",
  };

  it("builds a Canton CSI whose id matches the CSI derivation", () => {
    const { record } = prepareInstruction({ ...base, chain: CHAIN.CANTON, toParty: CA }, env);
    expect(record.chain).toBe("CANTON");
    expect(record.chainId).toBe(CANTON_CHAIN_ID);
    expect(record.cantonToParty).toBe(CA);
    expect(record.cantonAsset).toBe("tCAD");
    expect(record.pk).toBe(
      deriveInstructionId({ ...record, amount: BigInt(record.amount) })
    );
  });

  it("signs with the same EIP-712 envelope on both chains", async () => {
    const wallet = new Wallet(Wallet.createRandom().privateKey);
    const prepared = prepareInstruction({ ...base, chain: CHAIN.CANTON, toParty: CA }, env);
    const signed = await signInstruction(prepared, fakeSigner(wallet));
    expect(signed.signer).toBe(wallet.address);
    expect(recoverAddress(prepared.digest, signed.signature!)).toBe(wallet.address);

    const besu = prepareInstruction(
      { ...base, chain: CHAIN.BESU, asset: "0x00000000000000000000000000000000000000aa", toParty: "0x00000000000000000000000000000000000000bb" },
      env
    );
    expect(besu.record.chain).toBe("BESU");
    expect(besu.record.cantonToParty).toBeUndefined();
    expect(besu.digest).not.toBe(prepared.digest);
  });
});
