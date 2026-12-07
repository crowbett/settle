-- Two-phase transfers. A PENDING transfer reserves money without moving it: it raises the source's pending_debits and
-- the destination's pending_credits, and has no postings. It is resolved once, by a new transfer that references it:
-- POST moves all or part of the amount (with postings) and releases the rest; VOID, or EXPIRY once its time is up,
-- releases all of it. The journal stays append-only; open_pending_transfer is the mutable list of the unresolved ones.
--
-- Constraints on existing tables are added NOT VALID, which takes only brief locks: they hold for every new or changed
-- row at once, and V13 validates the existing rows (which the new columns' defaults already satisfy) without blocking
-- writes.
set local lock_timeout = '5s';

alter table account
    add column pending_debits  bigint not null default 0,
    add column pending_credits bigint not null default 0;
alter table account add constraint account_pending_non_negative
    check (pending_debits >= 0 and pending_credits >= 0) not valid;
-- A customer can never spend money it has already promised to a pending transfer.
alter table account add constraint customer_available_non_negative
    check (kind = 'SYSTEM' or balance - pending_debits >= 0) not valid;

alter table transfer
    add column type       varchar(16) not null default 'IMMEDIATE',
    add column pending_id uuid,
    add column expires_at timestamptz;
-- Existing transfers read as IMMEDIATE. The default stays for now: instances still running the previous release during
-- a rolling deploy insert transfers without a type. A later migration can drop it once none can be left.
alter table transfer add constraint transfer_type_known
    check (type in ('IMMEDIATE', 'PENDING', 'POST', 'VOID', 'EXPIRY')) not valid;
alter table transfer add constraint transfer_pending_expires
    check ((type = 'PENDING') = (expires_at is not null)) not valid;
alter table transfer add constraint transfer_resolution_references_pending
    check ((type in ('POST', 'VOID', 'EXPIRY')) = (pending_id is not null)) not valid;
alter table transfer add constraint transfer_pending_fk
    foreign key (pending_id) references transfer (id) not valid;

-- The unresolved pending transfers and when each expires: inserted with the pending transfer, deleted by whichever
-- resolution claims it first. Expiry reads it by deadline instead of scanning every pending transfer ever made.
create table open_pending_transfer (
    transfer_id uuid        primary key references transfer (id),
    expires_at  timestamptz not null
);
create index open_pending_transfer_expires_at_idx on open_pending_transfer (expires_at);

-- Only pending transfers that are still unresolved can be listed, with their own deadline.
create function assert_listable_pending() returns trigger language plpgsql as $$
begin
    if not exists (select 1 from transfer
                   where id = new.transfer_id and type = 'PENDING' and expires_at = new.expires_at)
       or exists (select 1 from transfer where pending_id = new.transfer_id) then
        raise exception 'transfer % is not an unresolved pending transfer expiring at %', new.transfer_id,
            new.expires_at using errcode = 'check_violation';
    end if;
    return new;
end
$$;

create trigger open_pending_transfer_listable before insert on open_pending_transfer
    for each row execute function assert_listable_pending();

-- A transfer that moves money has exactly its two postings: the amount out of the source and into the destination.
-- This also rejects a balanced pair appended to a committed transfer, which V10's sum check let through. Pending, void
-- and expiry transfers move no money and have none.
create or replace function assert_balanced(checked_transfer_id uuid) returns void language plpgsql as $$
declare
    checked transfer%rowtype;
    lines   bigint;
begin
    select * into checked from transfer where id = checked_transfer_id;
    if not found then
        raise exception 'transfer % does not exist', checked_transfer_id using errcode = 'foreign_key_violation';
    end if;
    select count(*) into lines from posting where transfer_id = checked_transfer_id;
    if checked.type in ('IMMEDIATE', 'POST')
       and (lines <> 2
            or not exists (select 1 from posting where transfer_id = checked.id
                           and account_id = checked.source_account_id and amount = -checked.amount)
            or not exists (select 1 from posting where transfer_id = checked.id
                           and account_id = checked.destination_account_id and amount = checked.amount)) then
        raise exception 'transfer % is not balanced', checked_transfer_id using errcode = 'check_violation';
    end if;
    if checked.type not in ('IMMEDIATE', 'POST') and lines > 0 then
        raise exception 'transfer % moves no money and cannot have postings', checked_transfer_id
            using errcode = 'check_violation';
    end if;
end
$$;

-- A resolution must match the pending transfer it resolves, stay within its amount, fall on the right side of its
-- expiry, and claim it from open_pending_transfer first. The unique index in V12 lets it be resolved only once.
create function assert_pending_resolution() returns trigger language plpgsql as $$
declare
    pending transfer%rowtype;
begin
    select * into pending from transfer where id = new.pending_id;
    if not found or pending.type <> 'PENDING' then
        raise exception 'transfer % does not resolve a pending transfer', new.id using errcode = 'check_violation';
    end if;
    if new.client_id <> pending.client_id
       or new.source_account_id <> pending.source_account_id
       or new.destination_account_id <> pending.destination_account_id
       or new.currency <> pending.currency then
        raise exception 'transfer % does not match pending transfer %', new.id, pending.id
            using errcode = 'check_violation';
    end if;
    if new.amount > pending.amount or (new.type <> 'POST' and new.amount <> pending.amount) then
        raise exception 'transfer % resolves a different amount than pending transfer % holds', new.id, pending.id
            using errcode = 'check_violation';
    end if;
    if (new.type = 'EXPIRY') <> (new.created_at >= pending.expires_at) then
        raise exception 'transfer % resolves pending transfer % on the wrong side of its expiry', new.id, pending.id
            using errcode = 'check_violation';
    end if;
    if exists (select 1 from open_pending_transfer where transfer_id = pending.id) then
        raise exception 'pending transfer % was not claimed before transfer % resolved it', pending.id, new.id
            using errcode = 'check_violation';
    end if;
    return new;
end
$$;

create trigger transfer_resolution_guard before insert on transfer
    for each row when (new.pending_id is not null) execute function assert_pending_resolution();

-- open_pending_transfer mirrors the journal: a pending transfer is listed in the transaction that creates it, and leaves
-- the list only in a transaction that records its resolution. Otherwise a hold could never expire, or could be claimed
-- without being resolved. Both are checked at commit, once the whole transaction is in.
create function assert_pending_listed() returns trigger language plpgsql as $$
begin
    if not exists (select 1 from open_pending_transfer where transfer_id = new.id)
       and not exists (select 1 from transfer where pending_id = new.id) then
        raise exception 'pending transfer % is not listed as open', new.id using errcode = 'check_violation';
    end if;
    return null;
end
$$;

create constraint trigger pending_transfer_listed
    after insert on transfer
    deferrable initially deferred
    for each row when (new.type = 'PENDING') execute function assert_pending_listed();

create function assert_unlisted_pending_resolved() returns trigger language plpgsql as $$
begin
    if not exists (select 1 from transfer where pending_id = old.transfer_id) then
        raise exception 'pending transfer % left the open list unresolved', old.transfer_id
            using errcode = 'check_violation';
    end if;
    return null;
end
$$;

create constraint trigger open_pending_transfer_resolved
    after delete on open_pending_transfer
    deferrable initially deferred
    for each row execute function assert_unlisted_pending_resolved();
