# settle

[![ci](https://github.com/crowbett/settle/actions/workflows/ci.yml/badge.svg)](https://github.com/crowbett/settle/actions/workflows/ci.yml)

A double-entry ledger and payments API: accounts, idempotent transfers and an append-only journal, built so that
money is never created, lost or moved twice, even under concurrent retries.

Java 25 · Spring Boot 4.2 · PostgreSQL 18 · Kafka · Flyway · Spring Modulith · Testcontainers

## How it stays correct

- **Double entry.** Every transfer writes a debit and a credit posting that sum to zero. Account balances are a cache of
  the journal, updated in the same transaction.
- **Exactly once.** `POST /transfers` requires an `Idempotency-Key`. A retry returns the original transfer
  (`Idempotent-Replayed: true`); the same key with a different body is rejected. Racing duplicates are settled by a
  unique constraint, so money moves once.
- **No deadlocks, no overdrafts.** Accounts are row-locked in id order before balances change; customer accounts cannot
  go negative.
- **The database agrees.** Postgres independently rejects unbalanced transfers (deferred constraint trigger), edits or
  deletes of history (append-only triggers), negative customer balances and currency mismatches (composite foreign
  keys).
- **Errors are RFC 9457 problem details**, e.g. `/problems/insufficient-funds`.

## Who can do what

- **OAuth2 client credentials** from an embedded Spring Authorization Server (no external IdP for dev or CI). JWT
  signature, expiry and issuer are checked, and each route's scope before the body is read; unlisted routes are denied.
- **Tenant isolation.** Clients see and debit only accounts they opened; another client's account is a 404, like a
  missing one. Idempotency keys are per client.
- **Audit trail.** Each change is recorded in the same transaction as the change; 401s, 403s, cross-client 404s and
  failures are recorded too. Append-only, like the journal.

## Events

- **Transactional outbox.** `TransferCompleted` is stored in the transfer's transaction (Spring Modulith's publication
  table) and sent to Kafka after commit; rollbacks never emit, and failed sends are retried every 30 s until acked.
- **Idempotent consumer.** The `reporting` module builds per-day volumes from the topic, claiming each event id in the
  same transaction as its effect, so redeliveries count once. Unreadable records go to a dead-letter topic.
- **Reconciliation.** Every 5 minutes one SQL snapshot compares each balance with the sum of its postings; any
  difference shows on a gauge and turns the `reconciliation` health component DOWN.

## Run it

Requires a JDK 25 (`mise install` reads `mise.toml`) and Docker. Amounts are integers in minor units (2500 = $25.00).

```sh
./gradlew bootRun          # Postgres and Kafka from compose.yaml, API on :8080, demo clients, /swagger-ui.html
TOKEN=$(curl -s -u demo-admin:demo-admin-secret -d grant_type=client_credentials \
  -d 'scope=accounts:read accounts:write transfers:write admin' localhost:8080/oauth2/token | jq -r .access_token)
curl -X POST localhost:8080/api/v1/transfers -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -H 'Idempotency-Key: 7f1c…' \
  -d '{"sourceAccountId":"…","destinationAccountId":"…","amount":2500,"currency":"USD"}'
```

## Test it

`./gradlew check` runs formatting, Error Prone + NullAway, unit and Testcontainers tests (Postgres, Kafka), and fails if
a Spring Modulith module (`account`, `transfer`, `reporting`, `audit`, `security`) reaches into another's internals.
Tests include 2,000 concurrent random transfers that must conserve money and match the journal, 16 racing requests on
one idempotency key, and a paused Kafka broker whose events must still arrive.
