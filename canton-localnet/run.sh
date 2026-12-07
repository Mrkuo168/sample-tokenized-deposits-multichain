#!/usr/bin/env bash
# Starts the Canton LocalNet, seeds the DepositToken contracts and prints the
# CDK context / env vars for the AWS stack.
#
# Prerequisites: dpm (Daml SDK 3.5.x), a Canton 3.x release unpacked at
# $CANTON_HOME, Java 17+, jq.
set -euo pipefail
cd "$(dirname "$0")"
: "${CANTON_HOME:?set CANTON_HOME to an unpacked Canton 3.x release}"

echo "==> Building DARs"
(cd ../tokenized-cash/daml/deposit-token && dpm build)
(cd ../tokenized-cash/daml/deposit-token-tests && dpm build)

echo "==> Starting Canton (log: log/canton.log)"
mkdir -p log
rm -f parties.json setup-input.json setup-output.json
"$CANTON_HOME/bin/canton" daemon -c canton.conf --bootstrap bootstrap.canton --log-file-name log/canton.log &
CANTON_PID=$!
trap 'echo "Canton still running as PID $CANTON_PID (kill $CANTON_PID to stop)"' EXIT

for _ in $(seq 1 120); do
  [ -f setup-input.json ] && break
  sleep 2
done
[ -f setup-input.json ] || { echo "Canton bootstrap did not finish; see log/canton.log"; exit 1; }

echo "==> Seeding IssuerConfig, SupplyState, Accounts, KYC"
dpm script \
  --dar ../tokenized-cash/daml/deposit-token-tests/.daml/dist/deposit-token-tests-0.1.0.dar \
  --script-name DepositToken.Setup:setup \
  --ledger-host localhost --ledger-port 5011 \
  --input-file setup-input.json --output-file setup-output.json

ISSUER=$(jq -r .issuer parties.json); CA=$(jq -r .ca parties.json); MX=$(jq -r .mx parties.json)
cat <<OUT

LocalNet is up. JSON Ledger API: http://localhost:7575 (no auth on LocalNet)

CDK context for the AWS stack (participant must be reachable from the Lambda VPC):
  -c cantonLedgerUrl=http://<participant-host>:7575 -c cantonAllowInsecureHttp=true \\
  -c cantonIssuerParty=$ISSUER \\
  -c cantonCaParty=$CA \\
  -c cantonMxParty=$MX

E2E:
  CHAIN=canton CA_WALLET=$CA MX_WALLET=$MX API_URL=... API_KEY=... npx ts-node scripts/e2e-test.ts
OUT
