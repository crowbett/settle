-- The reporting module's read model, built from TransferCompleted events consumed from Kafka. Delivery is at least
-- once, so each consumer records the event ids it has applied in the same transaction as their effect, and skips an
-- id it has already seen.

create table processed_event (
    consumer     varchar(64) not null,
    event_id     uuid        not null,
    processed_at timestamptz not null,
    primary key (consumer, event_id)
);

create table daily_volume (
    day            date       not null,
    currency       varchar(3) not null check (currency ~ '^[A-Z]{3}$'),
    transfer_count bigint     not null check (transfer_count > 0),
    amount         bigint     not null check (amount > 0),
    primary key (day, currency)
);
