/**
 * Generates golden vectors from the TypeScript reference implementation so the
 * Java port can be checked byte for byte (JUnit: ParityVectorsTest).
 *
 *   cd tokenized-cash && npm ci
 *   NODE_PATH=$PWD/node_modules npx ts-node --transpile-only -P tsconfig.json ../java/parity/gen-vectors.ts \
 *     > ../java/src/test/resources/parity/vectors.json
 */
import { Interface, Wallet, keccak256, toUtf8Bytes } from "ethers";
import {
  deriveInstructionId,
  buildCsi,
  hashTypedData,
  idempotencyKey,
  clientIdempotencyKey,
  referenceIdempotencyKey,
} from "../../tokenized-cash/lib/csi";
import { CHAIN, CHAIN_ID, INTENT } from "../../tokenized-cash/lib/constants";
import {
  cantonInstrumentAddress,
  cantonPartyAddress,
  cantonVerifyingContract,
  toDamlDecimal,
} from "../../tokenized-cash/lib/chains/canton/identity";
import { prepareInstruction } from "../../tokenized-cash/lib/instruction";

const ISSUER = "BankABC::1220" + "aa".repeat(32);
const CA = "AbcCA::1220" + "bb".repeat(32);
const MX = "AbcMX::1220" + "cc".repeat(32);
const env = {
  SETTLEMENT_CONTRACT: "0x00000000000000000000000000000000000000c0",
  CANTON_ISSUER_PARTY: ISSUER,
} as NodeJS.ProcessEnv;

const p = {
  messageDigest: keccak256(toUtf8Bytes("test-payment-001")),
  asset: "0x1234567890abcdef1234567890abcdef12345678",
  amount: 10n ** 18n,
  fromParty: "0xaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
  toParty: "0xbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
  valueTime: 1700000000,
  intent: 0,
  chainId: CHAIN_ID,
  createdAt: 1700000000,
  expiry: 1700003600,
  nonce: "0x" + "cc".repeat(32),
};
const idem = { asset: p.asset, amount: p.amount, fromParty: p.fromParty, toParty: p.toParty, intent: p.intent, chainId: p.chainId };

const base = {
  entity: "CA",
  amount: 10n ** 20n,
  messageDigest: "0x" + "12".repeat(32),
  nonce: "0x" + "34".repeat(32),
  idempotencyKey: "k",
  createdAtSeconds: 1765000000,
};
const canton = prepareInstruction({ ...base, chain: CHAIN.CANTON, intent: INTENT.BURN_AND_MINT, fromParty: CA, toParty: MX }, env);
const besu = prepareInstruction(
  { ...base, chain: CHAIN.BESU, intent: INTENT.MINT_ONLY, asset: "0x00000000000000000000000000000000000000aa", toParty: "0x00000000000000000000000000000000000000bb" },
  env
);
const strip = (r: any) => {
  const { updatedAt, createdTimestamp, ...rest } = r;
  return rest;
};

const wallet = new Wallet("0x" + "01".repeat(31) + "02");
const besuSig = wallet.signingKey.sign(besu.digest).serialized;
const settleAbi = new Interface([
  "function settle(((bytes32 instructionId,bytes32 messageDigest,address asset,uint256 amount," +
    "address fromParty,address toParty,uint64 valueTime,uint64 createdAt," +
    "uint64 expiry,uint8 intent,uint256 chainId,bytes32 nonce) instruction, bytes signature) report) external",
]);
const r = besu.record;
const settleCalldata = settleAbi.encodeFunctionData("settle", [
  {
    instruction: {
      instructionId: r.pk, messageDigest: r.messageDigest, asset: r.asset, amount: BigInt(r.amount),
      fromParty: r.fromParty, toParty: r.toParty, valueTime: r.valueTime, createdAt: r.createdAt,
      expiry: r.expiry, intent: r.intent, chainId: r.chainId, nonce: r.nonce,
    },
    signature: besuSig,
  },
]);

const out = {
  csi: {
    params: { ...p, amount: p.amount.toString() },
    instructionId: deriveInstructionId(p),
    typedDataHash: hashTypedData(buildCsi(p), "0xcccccccccccccccccccccccccccccccccccccccc"),
    idempotencyKeyRef123: idempotencyKey({ ...idem, reference: "ref-123" }),
    idempotencyKeyEmpty: idempotencyKey({ ...idem, reference: "" }),
    clientIdempotencyKey: clientIdempotencyKey("req-abc"),
    referenceIdempotencyKey: referenceIdempotencyKey(0, "CORE-REF-1"),
  },
  canton: {
    issuer: ISSUER,
    ca: CA,
    mx: MX,
    partyAddressCa: cantonPartyAddress(CA),
    instrumentAddress: cantonInstrumentAddress(ISSUER, "tCAD"),
    verifyingContract: cantonVerifyingContract(ISSUER),
    damlDecimals: ["100000000000000000000", "1500000000000000000", "100000000"].map((raw) => [raw, toDamlDecimal(raw)]),
  },
  prepared: {
    canton: { record: strip(canton.record), digest: canton.digest },
    besu: { record: strip(besu.record), digest: besu.digest },
  },
  signature: {
    privateKey: wallet.privateKey,
    address: wallet.address,
    digest: canton.digest,
    signature: wallet.signingKey.sign(canton.digest).serialized,
  },
  besuSettle: { signature: besuSig, calldata: settleCalldata },
};
process.stdout.write(JSON.stringify(out, null, 2) + "\n");
