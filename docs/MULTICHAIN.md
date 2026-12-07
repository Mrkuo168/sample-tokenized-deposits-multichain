# Multi-chain: Hyperledger Besu + Canton Network

This fork extends the AWS tokenized-deposits sample so the **same deposit token
(tCAD)** can be issued on two ledgers: the original permissioned **Besu** chain
and a bank-operated **Canton** private synchronizer. Design doc (zh-TW):
<https://claude.ai/artifact/R8oKbfcswDiADuiTAtNNEu>.

Scope of this iteration (phases 1–2):

| Decision | Choice |
|---|---|
| Canton topology | Bank-operated private synchronizer (not the Global Synchronizer) |
| Scenario | Dual issuance of one deposit token; no cross-chain DvP |
| Canton party custody | Node-hosted parties (option B): the relayer's Ledger API user has `actAs`, authorised by JWT |

## How it works

The control plane is unchanged and chain-agnostic: API Gateway → Intake (KMS
EIP-712 signing) → DynamoDB state machine → EventBridge → Stage Handler → SNS,
plus FX, collateral and reconciliation. Every instruction now carries a `chain`
attribute (`BESU` | `CANTON`), and DynamoDB Stream filters route it to that
chain's relayer and watcher.

```
POST /mint {chain:"CANTON", toParty:"AbcCA::1220…"}
  → Intake: CSI v2 signed by CA KMS key (EIP-712, Canton signing domain) → FUNDED
  → Stream filter chain=CANTON → Canton Relayer → JSON Ledger API v2 → Account_Credit
  → SUBMITTED (chainRef = updateId)
  → Canton Watcher finds SettlementReceipt(instructionId) → MINTED → EventBridge
  → Stage Handler: BURN_AND_MINT CA→MX on the same chain (Account_TransferTo, atomic)
  → TRANSFERRED → POST /redeem → Account_Debit → BURNED → MXN posted, collateral released, reconciled
```

| Concern | Besu | Canton |
|---|---|---|
| Adapter | `lib/chains/besu.ts` | `lib/chains/canton/adapter.ts` |
| Submit | `SettlementConsumer.settle()` signed by relayer KMS key | `submit-and-wait-for-transaction`, `commandId = instructionId` |
| MINT_ONLY | `Token.mint` | `Account_Credit` (actAs issuer) |
| BURN_AND_MINT | burn + mint in one tx | `Account_TransferTo` (actAs CA + MX, one tx) |
| BURN_ONLY | `Token.burn` | `Account_Debit` (actAs owner, readAs issuer) |
| Executed proof | `executed(instructionId)` | active `SettlementReceipt` with `instructionId` |
| Supply cap | none on-chain | `IssuerConfig.supplyCap`, enforced by `SupplyState_Adjust` |
| KYC / freeze | off-chain | `KycApproval` required to receive; `Holding_Freeze` |
| Regulator | off-chain audit items | observer on every contract + `AuditEvent` |

**CSI on Canton.** The CSI keeps its EIP-712 shape. Canton party ids and the
instrument symbol are mapped into its address fields with domain-separated
keccak256 (`lib/chains/canton/identity.ts`); the native ids ride alongside as
`cantonFromParty`, `cantonToParty`, `cantonAsset`. Canton CSIs use their own
EIP-712 domain (`chainId = 0x63616e74`, verifying contract derived from the
issuer party), so a Canton-signed instruction can never be replayed on Besu.
Under option B the ledger authorisation is the node-hosted party + JWT; the KMS
signature is the bank's off-ledger authorisation and audit evidence.

**Amounts.** Platform amounts stay 18-decimal integers. Daml `Decimal` has 10
decimals, so Canton requests with more precision are rejected with HTTP 400
rather than rounded.

**Retries.** Both adapters check "already executed" before submitting, so a
relayer retry after a successful settlement is recorded as `SUBMITTED` instead
of `FAILED` (this also closes that known gap on Besu).

## Layout

```
canton-localnet/                 Canton 3.x LocalNet: private synchronizer + participant, bootstrap, seed script
tokenized-cash/
  lib/chains/                    ChainAdapter interface, Besu + Canton adapters, signing domains
  lib/instruction.ts             one CSI builder/signer for intake and stage handler
  daml/deposit-token/            DepositToken Daml package (ledger DAR)
  daml/deposit-token-tests/      Daml Script tests + LocalNet Setup script
  lambdas/relayer, watcher       chain-agnostic; deployed once per chain (CHAIN env)
  lambdas/chain-reader           ?chain=besu|canton
.github/workflows/multichain-ci.yml   tsc, jest, cdk synth (with/without Canton), dpm build + dpm test
```

## Run it

1. **Canton LocalNet** (needs dpm with Daml SDK 3.5.x, a Canton 3.x release, Java 17, jq):
   `CANTON_HOME=/path/to/canton ./canton-localnet/run.sh`. It prints party ids and CDK context.
2. **Deploy** as in the main README, adding the Canton context:
   `npx cdk deploy -c cantonLedgerUrl=https://<participant>:7575 -c cantonIssuerParty=… -c cantonCaParty=… -c cantonMxParty=…`
   The participant's JSON Ledger API must be reachable from the Lambda VPC
   (internal NLB / PrivateLink, as for Besu). Put the Ledger API JWT in the
   `tokenized-cash/canton-ledger-token` secret (output `CantonLedgerTokenSecretArn`);
   leave it empty for an unauthenticated LocalNet.
3. **E2E**: `CHAIN=canton CA_WALLET=<ca party> MX_WALLET=<mx party> API_URL=… API_KEY=… npx ts-node scripts/e2e-test.ts`.
   Without `CHAIN` the original Besu flow runs unchanged.

## Security model (Canton path)

- **CSI signature is checked off-ledger.** Besu's settlement contract verifies the EIP-712 signature; Daml cannot. The Canton relayer re-derives the CSI from the stored record and refuses it unless it is signed by the CA or MX KMS key, its `instructionId` matches its fields, the Canton party ids match the signed addresses, and it has not expired (`lib/chains/canton/verify.ts`).
- **Two Ledger API users.** `tokenized-cash/canton-ledger-token`: the submitting user, `actAs` issuer/CA/MX, relayer only. `tokenized-cash/canton-ledger-read-token`: `readAs` only, for the watcher and chain reader. Issue both as short-lived JWTs from the bank IdP and rotate them in Secrets Manager.
- **TLS only.** The stack refuses a non-https `cantonLedgerUrl` (`-c cantonAllowInsecureHttp=true` exists for a throwaway LocalNet), and the client never sends a token over plain http to a non-loopback host. Use mTLS between the Lambda VPC and the participant in production.
- **Daml.** Holdings are signed by issuer and owner; only `Holding_Unfreeze` lifts a freeze; the supply cap limits issuance only; mint does not check KYC (issuer-controlled), receipts are unique per instruction only through commandId deduplication plus the relayer's receipt lookup (Canton 3.x has no contract keys).
- **Scans.** `.github/workflows/security-scan.yml` runs gitleaks (full history), npm audit (fails on high/critical runtime findings), semgrep and checkov on every PR.

## Known gaps (next phases)

- Canton watcher polls the ACS from Lambda; phase 3 moves it to an ECS service streaming `/v2/updates`.
- `SettlementReceipt` lookups scan the issuer's ACS; fine for a pilot, needs an index (PQS) at volume.
- Holding selection reads the ACS before submitting, so the Canton relayer runs with concurrency 1.
- Cross-chain movement (Lock → Mint → Burn with compensation) and CIP-56 interfaces are phase 3–4.
- Option A (external parties signing the prepared transaction hash with the KMS secp256k1 key) is not implemented.
- `canton-localnet` config and bootstrap were written against Canton 3.x docs and are not yet run end to end.
