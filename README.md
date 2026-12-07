# settle

[![ci](https://github.com/crowbett/settle/actions/workflows/ci.yml/badge.svg)](https://github.com/crowbett/settle/actions/workflows/ci.yml)

A double-entry ledger and payments API: accounts, idempotent transfers and an append-only journal, built so that
money is never created, lost or moved twice, even under concurrent retries.

Java 25 · Spring Boot 4.2 · PostgreSQL 18 · Flyway · Spring Modulith · Testcontainers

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

## Run it

Requires a JDK 25 (`mise install` reads `mise.toml`) and Docker.

```sh
./gradlew bootRun          # Postgres from compose.yaml, API on :8080, demo clients; Swagger UI at /swagger-ui.html
TOKEN=$(curl -s -u demo-admin:demo-admin-secret -d grant_type=client_credentials \
  -d 'scope=accounts:read accounts:write transfers:write admin' localhost:8080/oauth2/token | jq -r .access_token)
curl -X POST localhost:8080/api/v1/transfers -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -H 'Idempotency-Key: 7f1c…' \
  -d '{"sourceAccountId":"…","destinationAccountId":"…","amount":2500,"currency":"USD"}'
```

Amounts are integers in the currency's minor units (2500 USD = $25.00).

## Test it

`./gradlew check` runs formatting, Error Prone + NullAway, unit, module-boundary and Testcontainers tests. The
integration suite runs 2,000 concurrent random transfers and checks that money is conserved, no customer is overdrawn
and every balance matches its postings; it also races 16 requests on one idempotency key.

## Layout

`shared` (money, errors), `account` (accounts, balances, locking), `transfer` (journal, idempotency, statements),
`audit` and `security` are Spring Modulith modules; `ModularityTests` fails the build if one reaches into another's
internals.
