# Roadmap

## M1: ledger core (done)
Accounts, idempotent transfers, append-only journal, Postgres-enforced invariants, statements, problem details,
Testcontainers suite, CI.

## M2: authentication, authorization and audit (done)
- [x] OAuth2 resource server validating JWTs. Machine clients authenticate with client credentials (payments APIs are
  B2B), using Spring Authorization Server so dev, tests and CI need no external IdP.
- [x] Scopes: `accounts:read`, `accounts:write`, `transfers:write`; opening `SYSTEM` accounts needs an admin scope.
- [x] Ownership: an account belongs to the client that opened it. Clients see and debit only their own accounts; another
  client's account returns 404 so existence is not leaked.
- [x] Idempotency keys are scoped per client (new migration: unique on client and key).
- [x] Audit trail: append-only `audit_event` table (actor, action, resource, outcome, request id, time) written in the
  same transaction as the change; denied and failed requests are audited too.
- [x] Done when: tests cover 401, 403, cross-client 404, per-client idempotency, and audit rows for success and denial.

## M3: events and reconciliation (done)
- [x] Publish `TransferCompleted` as a Spring Modulith application event inside the transfer transaction (the
  `event_publication` table is the transactional outbox), externalised to Kafka.
- [x] Consumer side idempotent: at-least-once delivery never double-applies.
- [x] Scheduled reconciliation proving every cached balance equals its posting sum, exposed as a metric and a health
  indicator.
- [x] Done when: a Testcontainers Kafka test shows the event arrives after commit, is not sent on rollback, and is
  redelivered after a simulated broker outage.

## M4: observability, performance and packaging (done)
- [x] Micrometer metrics with a Prometheus endpoint, OpenTelemetry tracing, structured JSON logs.
- [x] A Gatling (Java DSL) load test; record measured throughput and latency in the README with hardware stated.
- [x] Container image via `bootBuildImage`; compose file runs the full stack.
- [x] Draft résumé bullets from the measured results only.
- [x] Live deployment: decided against. `docker compose --profile app up` is the demo; a public instance would expose
  the demo admin credentials the README publishes, and free tiers sleep or are too small for Postgres plus Kafka.

## M5: two-phase transfers and releases (done)
Holds for the payment gateway (`tender`): reserve funds now, move them later or give them back. Modelled on two-phase
transfers, so history stays append-only.
- [x] `POST /transfers` with `"pending": true` and a timeout reserves the amount without moving it. Accounts track
  `pending_debits` and `pending_credits`, and a customer's balance minus its pending debits can never go negative
  (check constraint).
- [x] Resolving a pending transfer is a new transfer that references it: `POST /transfers/{id}/post` (optionally a
  smaller amount; the rest is released) or `POST /transfers/{id}/void`. A unique index lets each pending transfer
  resolve once, so a racing post and void cannot both win; the loser gets a 409 problem.
- [x] Expiry: a scheduled job expires pending transfers past their timeout, and posting one after its timeout is refused.
- [x] Events for pending, posted and voided transfers; the daily volume report counts posted money only.
- [x] Reconciliation also checks each account's pending totals against its unresolved pending transfers.
- [x] Releases: a `v*` tag runs the gate, smoke-tests the image and publishes `ghcr.io/crowbett/settle:<version>`.
- [x] Done when: tests prove a racing post and void resolve once, partial posts release the remainder, expired holds
  free their funds, and concurrent holds and transfers never overdraw an account; `v0.2.0` is published.

## v0.2.1: fixes found by tender (done)
- [x] A request racing another with the same idempotency key waits for it and replays its transfer. Before, it could be
  refused instead (insufficient funds, or a hold already resolved), telling a client whose retry succeeded that it
  failed. Requests take a transaction-scoped advisory lock on their client and key before anything else.
- [x] Images for linux/amd64 and linux/arm64, each smoke-tested on its own architecture, under one tag.

## v0.3.0: a narrower scope for gateways (done)
- [x] An `accounts:system` scope opens `SYSTEM` accounts and grants nothing else, so a gateway that needs clearing
  accounts no longer holds `admin`, which also reads every client's volume. `admin` still opens them.
- [x] Published as `v0.3.0`; tender pins it and drops `admin`.
