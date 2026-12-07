# settle

[![ci](https://github.com/crowbett/settle/actions/workflows/ci.yml/badge.svg)](https://github.com/crowbett/settle/actions/workflows/ci.yml)

A double-entry ledger and payments API: accounts, idempotent transfers and an append-only journal, built so that
money is never created, lost or moved twice, even under concurrent retries.

Java 25 · Spring Boot 4.2 · PostgreSQL 18 · Kafka · Flyway · Spring Modulith · Testcontainers · Gatling

## Guarantees

- **Double entry.** Every transfer posts a debit and credit that sum to zero; balances update in the same transaction.
- **Exactly once.** `POST /transfers` requires an `Idempotency-Key`: a retry returns the original transfer
  (`Idempotent-Replayed: true`), a different body is rejected, and racing duplicates lose to a unique constraint.
- **No deadlocks, no overdrafts.** Accounts are row-locked in id order; customer accounts cannot go negative.
- **Holds.** A pending transfer reserves funds until posted (in full or part), voided or expired, and resolves once.
- **The database agrees.** Postgres triggers and constraints also reject unbalanced transfers, edits to history,
  spending held money, a hold resolved twice and currency mismatches. Errors are RFC 9457 problem details.
- **OAuth2 client credentials** (embedded Authorization Server): scopes checked per route, unlisted routes denied.
- **Tenant isolation.** Clients reach only accounts they opened (others 404); idempotency keys are per client.
- **Audit trail.** Each change, and each 401, 403, cross-client 404 and failure, is recorded append-only.

## Events and operations

- **Transactional outbox.** Events are saved with the transfer and sent to Kafka after commit; failures retry every 30 s.
  Moved money goes to `settle.transfers`; each hold's life (created, posted, voided, expired) to its own topic.
- **Idempotent consumer.** Per-day volumes, one transaction per poll; redeliveries count once, bad records go to a DLT.
- **Reconciliation.** Every 5 minutes one SQL snapshot checks balances and holds against the journal (gauge, health).
- **Observability.** Prometheus metrics (`metrics:read` scope), OpenTelemetry traces through Kafka, JSON logs with ids.

## Performance

Measured with `src/gatling` against the compose stack on an Apple M3 Pro (12 cores, 18 GB; Docker VM 12 CPUs, 8 GB),
Gatling on the same machine: closed model, 60 s per run after a warm-up, random transfers among 1,000 funded accounts.

| Concurrent clients | Transfers/s | p50   | p95   | p99    | Failed |
|--------------------|-------------|-------|-------|--------|--------|
| 16                 | 1,658       | 8 ms  | 17 ms | 24 ms  | 0      |
| 32                 | 1,590       | 17 ms | 41 ms | 64 ms  | 0      |
| 64                 | 1,622       | 32 ms | 85 ms | 126 ms | 0      |

After 337,711 transfers: 0 balance mismatches, each counted once; sampled every 5 s, the consumer lagged ≤ 269 events.

## Run it

Needs JDK 25 (`mise install`) and Docker. Amounts are integers in minor units (2500 = $25.00). Each `v*` tag publishes
a gated, smoke-tested image: `docker pull ghcr.io/crowbett/settle:0.2.0`.

```sh
./gradlew bootRun     # Postgres and Kafka from compose.yaml, API on :8080, demo clients, /swagger-ui.html
./gradlew bootBuildImage && docker compose --profile app up    # or everything in containers
TOKEN=$(curl -s -u demo-admin:demo-admin-secret -d grant_type=client_credentials \
  -d 'scope=accounts:read accounts:write transfers:write admin' localhost:8080/oauth2/token | jq -r .access_token)
curl -X POST localhost:8080/api/v1/transfers -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -H 'Idempotency-Key: 7f1c…' -d '{"sourceAccountId":"…","destinationAccountId":"…","amount":2500,"currency":"USD"}'
```

## Test it

`./gradlew check` runs formatting, Error Prone + NullAway, unit and Testcontainers tests (Postgres, Kafka) and Spring
Modulith's module boundaries. Tests include 2,000 concurrent transfers and holds that must never overdraw, racing posts
and voids, 16 racing requests on one key and a paused Kafka broker whose events must still arrive.
