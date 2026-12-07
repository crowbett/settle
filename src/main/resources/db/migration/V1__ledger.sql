-- Accounts hold a cached balance; postings are the source of truth. Both are guarded here as well as in the
-- application, so a bug or a manual write cannot unbalance the books.

create table account (
    id         uuid         primary key,
    name       varchar(100) not null,
    currency   varchar(3)   not null check (currency ~ '^[A-Z]{3}$'),
    kind       varchar(16)  not null check (kind in ('CUSTOMER', 'SYSTEM')),
    balance    bigint       not null default 0,
    version    bigint       not null default 0,
    created_at timestamptz  not null,
    constraint account_id_currency_key unique (id, currency),
    constraint customer_balance_non_negative check (kind = 'SYSTEM' or balance >= 0)
);

create table transfer (
    id                     uuid         primary key,
    idempotency_key        varchar(255) not null,
    request_hash           varchar(64)  not null,
    source_account_id      uuid         not null,
    destination_account_id uuid         not null,
    amount                 bigint       not null check (amount > 0),
    currency               varchar(3)   not null,
    description            varchar(255),
    created_at             timestamptz  not null,
    constraint transfer_idempotency_key_key unique (idempotency_key),
    constraint transfer_distinct_accounts check (source_account_id <> destination_account_id),
    constraint transfer_source_fk foreign key (source_account_id, currency) references account (id, currency),
    constraint transfer_destination_fk foreign key (destination_account_id, currency) references account (id, currency)
);

create sequence posting_seq increment by 50;

create table posting (
    id          bigint      primary key,
    transfer_id uuid        not null references transfer (id),
    account_id  uuid        not null,
    amount      bigint      not null check (amount <> 0),
    currency    varchar(3)  not null,
    created_at  timestamptz not null,
    constraint posting_account_fk foreign key (account_id, currency) references account (id, currency)
);

create index posting_account_id_idx on posting (account_id, id);
create index posting_transfer_id_idx on posting (transfer_id);

-- Every transfer's postings must sum to zero, checked at commit once all of them are inserted.
create function assert_transfer_balanced() returns trigger language plpgsql as $$
begin
    if (select count(*) from posting where transfer_id = new.id) < 2
       or (select sum(amount) from posting where transfer_id = new.id) <> 0 then
        raise exception 'transfer % is not balanced', new.id using errcode = 'check_violation';
    end if;
    return null;
end
$$;

create constraint trigger transfer_balanced
    after insert on transfer
    deferrable initially deferred
    for each row execute function assert_transfer_balanced();

-- The journal is append-only: history is corrected with new entries, never edited.
create function reject_journal_mutation() returns trigger language plpgsql as $$
begin
    raise exception '% is append-only', tg_table_name using errcode = 'restrict_violation';
end
$$;

create trigger transfer_append_only before update or delete or truncate on transfer
    for each statement execute function reject_journal_mutation();
create trigger posting_append_only before update or delete or truncate on posting
    for each statement execute function reject_journal_mutation();
