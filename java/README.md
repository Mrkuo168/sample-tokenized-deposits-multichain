# Tokenized Cash Platform: Java 21 / Spring Boot 4.2 + Vue 3

This directory (with `../vue`) is the first phase of porting the TypeScript
control plane in `../tokenized-cash` to a Java backend and a Vue 3 console,
for banks whose delivery standard is Java / Spring Boot / Vue. The TypeScript
code stays in place until the port reaches parity; both are tested in CI.

## Versions and why

| Component | Version | Reason |
|---|---|---|
| JDK | 21 (LTS) | Virtual threads for the blocking JDBC and RPC calls; minimum the target standard asks for. Runs on 25 as well. |
| Spring Boot | **4.2.0** (Framework 7.1, Security 7.2) | Spring Boot 3.5 open-source support ended on 2026-06-30, so a new codebase on 3.5.x would start out of OSS support. 4.2 is the current release line and has the longest remaining OSS window; 4.1 ends sooner. If a "3.5.9+" floor is read literally, 4.2 satisfies it. |
| web3j | 5.0.2 | Besu JSON-RPC, ABI encoding, secp256k1 signing. |
| PostgreSQL | 16 (Flyway migrations) | Replaces DynamoDB (backlog BL-02). H2 in PostgreSQL mode is used for the demo profile and unit tests only. |
| Vue | 3.5 + Vite 8 + TypeScript 5.9 | See `../vue/README.md`. |

## Layout

```
java/
  pom.xml                     Spring Boot 4.2 parent, CycloneDX SBOM at package (BL-07)
  Dockerfile                  multi-arch (amd64/arm64), distroless java21, uid 65532 (BL-06)
  parity/gen-vectors.ts       produces golden vectors from the TS code
  src/main/java/com/sample/tokenizedcash/
    csi/       EIP-712 Canonical Settlement Instruction: hashing, ids, idempotency keys, signature recovery
    domain/    instruction record, lifecycle, collateral, redemption posting, reconciliation, FX rate
    chain/     ChainAdapter interface, router (ChainAdapters), signing domains
      besu/    web3j adapter: settle(), executed(), balances, receipts
      canton/  JSON Ledger API v2 client, party identity, CA/MX signer verification
      sim/     in-memory ledger for the demo profile and tests
    signer/    CsiSigner; local-key signer (refuses to start unless explicitly allowed)
    store/     JdbcClient repository, all statements use bind parameters
    audit/     append-only audit trail: actor, before/after JSON, SHA-256 hash chain (BL-11)
    service/   intake (mint/redeem), relayer, watcher, stage handlers, scheduler
    fx/        FX rate store and Bank of Canada source
    api/       REST controllers
    security/  OAuth2 JWT resource server + RBAC, demo HTTP Basic mode (BL-08)
  src/main/resources/db/migration   Flyway: common schema + PostgreSQL append-only trigger
```

## TypeScript to Java mapping

| TypeScript (tokenized-cash) | Java |
|---|---|
| `lib/csi.ts`, `lib/instruction.ts` | `csi/CsiCodec`, `csi/Signatures`, `service/InstructionFactory` |
| `lib/chains/{index,domain}.ts` | `chain/ChainAdapters`, `chain/ChainDomains` |
| `lib/chains/besu.ts` | `chain/besu/BesuAdapter` |
| `lib/chains/canton/*` | `chain/canton/{LedgerClient,CantonAdapter,CantonIdentity,CantonVerifier}` |
| `lib/dynamo.ts` (DynamoDB tables) | `store/InstructionStore` (PostgreSQL) |
| `lambdas/intake` | `service/IntakeService`, `api/IntakeController` |
| `lambdas/relayer` (DynamoDB stream) | `service/RelayerService` (lease-based polling) |
| `lambdas/watcher` | `service/WatcherService` |
| `lambdas/stage-handlers` (EventBridge) | `service/StageHandler`, run in the watcher's DB transaction |
| `lambdas/fx`, `lib/fx.ts` | `fx/*`, `api/FxController` |
| `lambdas/chain-reader` | `api/ChainController` |
| `lambdas/instructions` | `api/InstructionController` |
| `web-ui` (React) | `../vue` (Vue 3) |

Parity is checked by `ParityVectorsTest`: instruction ids, EIP-712 digests,
idempotency keys, Canton identity hashes, prepared records, ECDSA signatures
and Besu `settle()` calldata must match the TypeScript output byte for byte.

## REST API

| Method and path | Role |
|---|---|
| `POST /mint` (header `Idempotency-Key`) | ISSUER |
| `POST /redeem` (header `Idempotency-Key`) | REDEEMER |
| `GET /instructions`, `GET /instructions/{id}` (with collateral, posting, reconciliation, audit before/after) | any role |
| `GET /fx/rate`, `POST /fx/convert` | any role |
| `POST /fx/rate` | FX_ADMIN |
| `GET /chain/token`, `/chain/balance`, `/chain/executed`, `/chain/block` (`?chain=BESU|CANTON`) | any role |
| `GET /audit/verify` (recomputes the hash chain) | AUDITOR |
| `GET /actuator/health` | public |

Roles come from the JWT `roles` claim (`platform.security.roles-claim`).
Anything not listed is denied.

## Behaviour that differs from the TypeScript version on purpose

- Mint is accepted only from the CA entity (the TS intake did not check).
- Watcher marks an instruction `FAILED` with `CONFIRMATION_TIMEOUT` after
  `platform.workers.confirmation-timeout` (default 15 min) instead of waiting forever (BL-10).
- Stage handlers run in the same database transaction as the watcher's
  confirmation, so a crash cannot leave a confirmed instruction without its posting.
- Every state change writes an audit row with actor, before and after; rows are
  hash-chained and PostgreSQL rejects UPDATE/DELETE on `audit_event` (BL-11).
- 500 responses return `Internal error` only; no exception text leaks.
- CORS is an explicit allow-list (default none), not `*`.
- Outbound HTTPS is limited to TLS 1.3/1.2 (`config/TlsClients`); `application-tls.yaml`
  turns on server TLS with the same protocols.
- Canton uses the JSON Ledger API v2, as the TS adapter does.

## Run

```bash
# tests (H2; the PostgreSQL migration test runs when Docker is available)
mvn -B verify

# demo: H2, simulated Besu and Canton, HTTP Basic users maker / fx / auditor
mvn -B package -DskipTests
java -jar target/tokenized-cash-platform-0.1.0-SNAPSHOT.jar --spring.profiles.active=demo
DEMO_AUTH=maker:maker-demo-pw   # demo profile only
curl --user "$DEMO_AUTH" -H 'Idempotency-Key: demo-1' -H 'Content-Type: application/json' \
  -d '{"chain":"BESU","asset":"0x00000000000000000000000000000000000000aa","amount":"5000000","toParty":"0x00000000000000000000000000000000000000ca"}' \
  localhost:8080/mint

# production-style: PostgreSQL + OAuth2
DATABASE_URL=jdbc:postgresql://db:5432/tokenized_cash DATABASE_USER=... DATABASE_PASSWORD=... \
OAUTH2_ISSUER_URI=https://idp.example/realms/bank \
java -jar target/tokenized-cash-platform-0.1.0-SNAPSHOT.jar
```

Images: `docker buildx build --platform linux/amd64,linux/arm64 -t tokenized-cash-platform java/`.

## Not yet in this phase

| Next | Backlog |
|---|---|
| HSM signer (PKCS#11) and cloud KMS signers; only the local-key signer exists now | security |
| OpenAPI 3.1 document and webhook notifications | BL-09 |
| Batch and housekeeping jobs (idempotency purge is in the store, not yet scheduled) | BL-14 |
| Maker-checker on mint/redeem, Daml risk-control co-signer alignment | security |
| Helm chart / Terraform 1.5.7 modules for the Java and Vue images | BL-01, BL-06 |
| Remove the TypeScript control plane after parity sign-off | BL-05 |
