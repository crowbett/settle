-- Who did what, to what, and how it ended. A change is recorded in the transaction that makes it, so it can never
-- commit without its record; denied and failed requests are recorded in a transaction of their own.

create table audit_event (
    id          bigint       generated always as identity primary key,
    occurred_at timestamptz  not null,
    actor       varchar(100) not null,
    action      varchar(64)  not null,
    resource    varchar(255) not null,
    outcome     varchar(16)  not null check (outcome in ('SUCCESS', 'DENIED', 'FAILED')),
    detail      varchar(255),
    request_id  varchar(64)
);

create index audit_event_actor_occurred_at_idx on audit_event (actor, occurred_at);
create index audit_event_request_id_idx on audit_event (request_id);

-- Like the journal, the trail is append-only.
create trigger audit_event_append_only before update or delete or truncate on audit_event
    for each statement execute function reject_journal_mutation();
