#!/usr/bin/env bash
# Smoke-tests a running stack over HTTP with the demo clients: token, accounts, a transfer, the event reaching the
# reporting consumer through Kafka, and a metrics scrape. Usage: scripts/smoke-test.sh [base-url]
set -euo pipefail

base=${1:-http://localhost:8080}

for _ in $(seq 1 90); do
  curl -fs "$base/actuator/health/readiness" >/dev/null && break
  sleep 2
done
curl -fs "$base/actuator/health/readiness" >/dev/null

token=$(curl -fs -u demo-admin:demo-admin-secret -d grant_type=client_credentials \
  -d 'scope=accounts:read accounts:write transfers:write admin metrics:read' "$base/oauth2/token" | jq -r .access_token)
auth="Authorization: Bearer $token"

open_account() {
  curl -fs -H "$auth" -H 'Content-Type: application/json' \
    -d "{\"name\":\"$1\",\"currency\":\"USD\",\"kind\":\"$2\"}" "$base/api/v1/accounts" | jq -r .id
}
treasury=$(open_account treasury SYSTEM)
alice=$(open_account alice CUSTOMER)

counted() {
  curl -fs -H "$auth" "$base/api/v1/reports/daily-volume?day=$1" | jq '[.currencies[].transferCount] | add // 0'
}
today=$(date -u +%F)
before=$(counted "$today")

transfer=$(curl -fs -H "$auth" -H 'Content-Type: application/json' -H "Idempotency-Key: smoke-$(date +%s%N)" \
  -d "{\"sourceAccountId\":\"$treasury\",\"destinationAccountId\":\"$alice\",\"amount\":2500,\"currency\":\"USD\"}" \
  "$base/api/v1/transfers" | jq -r .id)
echo "transfer $transfer"

for _ in $(seq 1 30); do
  after=$(counted "$today")
  [ "$after" -gt "$before" ] && break
  sleep 1
done
[ "$after" -gt "$before" ] || { echo "the transfer event never reached the daily volume report" >&2; exit 1; }
echo "daily volume for $today went from $before to $after transfers"

metrics=$(curl -fs -H "$auth" "$base/actuator/prometheus")
grep -q '^settle_reconciliation_mismatched_accounts' <<<"$metrics"
echo "smoke test passed"
