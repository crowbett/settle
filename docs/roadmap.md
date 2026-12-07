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
