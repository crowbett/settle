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
- **The database agrees.** Postgres independently rejects unbalanced transfers (deferred constraint trigger), edits or
  deletes of history (append-only triggers), negative customer balances and currency mismatches (composite foreign
  keys). Errors are RFC 9457 problem details, e.g. `/problems/insufficient-funds`.
- **OAuth2 client credentials** from an embedded Spring Authorization Server. JWT signature, expiry and issuer are
  checked, and each route's scope before the body is read; unlisted routes are denied.
- **Tenant isolation.** Clients reach only accounts they opened; others 404 like missing ones. Keys are per client.
- **Audit trail.** Each change, and each 401, 403, cross-client 404 and failure, is recorded append-only.

## Events and operations

- **Transactional outbox.** `TransferCompleted` is stored in the transfer's transaction and sent to Kafka after commit;
  rollbacks never emit, and failed sends are retried every 30 s until acked.
- **Idempotent consumer.** The `reporting` module builds per-day volumes a poll at a time, claiming the event ids in the
  same transaction as their effect, so redeliveries count once. Unreadable records go to a dead-letter topic.
- **Reconciliation.** Every 5 minutes one SQL snapshot compares each balance with the sum of its postings; a difference
  shows on a gauge and turns the `reconciliation` health component DOWN.
- **Observability.** Prometheus metrics (`metrics:read` scope), OpenTelemetry traces through Kafka, JSON logs with ids.

## Performance

Measured with `src/gatling` against the compose stack on an Apple M3 Pro (12 cores, 18 GB; Docker VM 12 CPUs, 8 GB),
Gatling on the same machine: closed model, 60 s per run after a warm-up, random transfers among 1,000 funded accounts.

| Concurrent clients | Transfers/s | p50   | p95   | p99    | Failed |
|--------------------|-------------|-------|-------|--------|--------|
| 16                 | 1,678       | 8 ms  | 16 ms | 22 ms  | 0      |
| 32                 | 1,576       | 17 ms | 42 ms | 65 ms  | 0      |
| 64                 | 1,731       | 32 ms | 78 ms | 110 ms | 0      |

After 348,604 transfers: 0 reconciliation mismatches, each transfer counted once by the consumer, which sampled every
5 s was at most 381 events behind the ledger.

## Run it

Needs JDK 25 (`mise install`) and Docker. Amounts are integers in minor units (2500 = $25.00).

```sh
./gradlew bootRun     # Postgres and Kafka from compose.yaml, API on :8080, demo clients, /swagger-ui.html
./gradlew bootBuildImage && docker compose --profile app up    # or everything in containers
TOKEN=$(curl -s -u demo-admin:demo-admin-secret -d grant_type=client_credentials \
  -d 'scope=accounts:read accounts:write transfers:write admin' localhost:8080/oauth2/token | jq -r .access_token)
curl -X POST localhost:8080/api/v1/transfers -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -H 'Idempotency-Key: 7f1c…' -d '{"sourceAccountId":"…","destinationAccountId":"…","amount":2500,"currency":"USD"}'
USERS=32 ./gradlew gatlingRun    # load test against the running stack
```

## Test it

`./gradlew check` runs formatting, Error Prone + NullAway, unit and Testcontainers tests (Postgres, Kafka), and Spring
Modulith's check that no module (`account`, `transfer`, `reporting`, `audit`, `security`) reaches into another's
internals. Tests include 2,000 concurrent transfers that must conserve money, 16 racing requests on one idempotency
key, and a paused Kafka broker whose events must still arrive. CI also smoke-tests the built image over HTTP.
