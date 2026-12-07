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

## Run it

Requires a JDK 25 (`mise install` reads `mise.toml`) and Docker.

```sh
./gradlew bootRun          # starts Postgres from compose.yaml, then the API on :8080
open http://localhost:8080/swagger-ui/index.html
```

```sh
curl -X POST localhost:8080/api/v1/transfers \
  -H 'Content-Type: application/json' -H 'Idempotency-Key: 7f1c…' \
  -d '{"sourceAccountId":"…","destinationAccountId":"…","amount":2500,"currency":"USD"}'
```

Amounts are integers in the currency's minor units (2500 USD = $25.00).

## Test it

```sh
./gradlew check            # format, Error Prone + NullAway, unit, module-boundary and Testcontainers tests
```

The integration suite runs 2,000 concurrent random transfers and checks that money is conserved, no customer is
overdrawn and every balance matches its postings; it also races 16 requests on one idempotency key.

## Layout

`shared` (money, errors), `account` (accounts, balances, locking) and `transfer` (journal, idempotency, statements) are
Spring Modulith modules; `ModularityTests` fails the build if one reaches into another's internals.
