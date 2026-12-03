#!/usr/bin/env bash
set -euo pipefail

# Seeds local backend without a live MT5 terminal and verifies idempotent batch replay.
# Usage: ./fixtures/mt5/seed_phase3.sh [API_BASE_URL]

API_BASE="${1:-http://localhost:8080}"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

DEMO_EMAIL="${DEMO_EMAIL:-demo.trader@tradingjournal.local}"
DEMO_PASSWORD="${DEMO_PASSWORD:-DemoPass!2026}"

json_get() {
  python3 -c '
import json, sys
data = json.load(sys.stdin)
for key in sys.argv[1:]:
    data = data[int(key)] if isinstance(data, list) else data[key]
print(data)
' "$@"
}

find_demo_account_id() {
  python3 -c '
import json, sys
accounts = json.load(sys.stdin)
for acc in accounts:
    if acc.get("mt5Server") == "ICMarketsSC-Demo" and acc.get("mt5LoginMasked") == "****3456":
        print(acc["id"])
        sys.exit(0)
sys.exit(1)
'
}

echo "==> 1. Register or login demo user (${DEMO_EMAIL})"
AUTH_RESP=$(curl -sS -X POST "${API_BASE}/api/v1/auth/register" \
  -H "Content-Type: application/json" \
  -d "{\"email\":\"${DEMO_EMAIL}\",\"password\":\"${DEMO_PASSWORD}\",\"fullName\":\"Demo Trader\"}" || true)

if echo "${AUTH_RESP}" | grep -q '"accessToken"'; then
  JWT=$(echo "${AUTH_RESP}" | json_get accessToken)
else
  AUTH_RESP=$(curl -sS -f -X POST "${API_BASE}/api/v1/auth/login" \
    -H "Content-Type: application/json" \
    -d "{\"email\":\"${DEMO_EMAIL}\",\"password\":\"${DEMO_PASSWORD}\"}")
  JWT=$(echo "${AUTH_RESP}" | json_get accessToken)
fi

echo "==> 2. Create or fetch MT5_SYNC account (ICMarketsSC-Demo / 50123456)"
ACC_RESP=$(curl -sS -X POST "${API_BASE}/api/v1/accounts" \
  -H "Authorization: Bearer ${JWT}" \
  -H "Content-Type: application/json" \
  -d '{
    "accountName": "IC Markets Demo 01",
    "brokerName": "IC Markets",
    "mt5Server": "ICMarketsSC-Demo",
    "mt5Login": "50123456",
    "accountType": "DEMO",
    "sourceType": "MT5_SYNC",
    "currency": "USD",
    "timezone": "Asia/Bangkok",
    "initialBalance": "10000.0000"
  }')

if echo "${ACC_RESP}" | grep -q '"id"'; then
  ACCOUNT_ID=$(echo "${ACC_RESP}" | json_get id)
else
  ACCOUNTS_JSON=$(curl -sS -f -X GET "${API_BASE}/api/v1/accounts" \
    -H "Authorization: Bearer ${JWT}")
  ACCOUNT_ID=$(echo "${ACCOUNTS_JSON}" | find_demo_account_id)
fi
echo "    Account ID: ${ACCOUNT_ID}"

echo "==> 3. Create or rotate MT5 integration token (token kept in memory only, not echoed)"
CONN_RESP=$(curl -sS -X POST "${API_BASE}/api/v1/mt5/connections" \
  -H "Authorization: Bearer ${JWT}" \
  -H "Content-Type: application/json" \
  -d "{\"tradingAccountId\":\"${ACCOUNT_ID}\",\"initialImportDays\":90}")

if echo "${CONN_RESP}" | grep -q '"integrationToken"'; then
  EA_TOKEN=$(echo "${CONN_RESP}" | json_get integrationToken)
else
  EXISTING_CONN=$(curl -sS -f -X GET "${API_BASE}/api/v1/mt5/connections/account/${ACCOUNT_ID}" \
    -H "Authorization: Bearer ${JWT}")
  INTEGRATION_ID=$(echo "${EXISTING_CONN}" | json_get id)
  ROTATE_RESP=$(curl -sS -f -X POST "${API_BASE}/api/v1/mt5/connections/${INTEGRATION_ID}/rotate" \
    -H "Authorization: Bearer ${JWT}")
  EA_TOKEN=$(echo "${ROTATE_RESP}" | json_get integrationToken)
fi

echo "==> 4. Send batch 01 (deposit + EURUSD closed + XAUUSD open)"
curl -sS -f -X POST "${API_BASE}/api/v1/mt5/sync/batches" \
  -H "X-Integration-Token: ${EA_TOKEN}" \
  -H "Content-Type: application/json" \
  --data @"${SCRIPT_DIR}/batch_01_normal_and_deposit.json"
echo ""

echo "==> 5. Send batch 02 (XAUUSD partial+final close + GBPUSD loss + withdrawal)"
curl -sS -f -X POST "${API_BASE}/api/v1/mt5/sync/batches" \
  -H "X-Integration-Token: ${EA_TOKEN}" \
  -H "Content-Type: application/json" \
  --data @"${SCRIPT_DIR}/batch_02_partial_close_and_loss.json"
echo ""

echo "==> 6. Send heartbeat fixture (syncs final balance/equity 9670.0500 & EA version)"
curl -sS -f -X POST "${API_BASE}/api/v1/mt5/sync/heartbeat" \
  -H "X-Integration-Token: ${EA_TOKEN}" \
  -H "Content-Type: application/json" \
  --data @"${SCRIPT_DIR}/heartbeat.json"
echo ""

echo "==> 7. Replay batch 01 to verify idempotency (expect insertedCount=0, duplicateCount=4)"
curl -sS -f -X POST "${API_BASE}/api/v1/mt5/sync/batches" \
  -H "X-Integration-Token: ${EA_TOKEN}" \
  -H "Content-Type: application/json" \
  --data @"${SCRIPT_DIR}/batch_01_normal_and_deposit.json"
echo ""
