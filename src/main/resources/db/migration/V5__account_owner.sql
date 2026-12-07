-- Every account belongs to the client that opened it, and only that client can read or debit it. Accounts opened
-- before authentication existed are backfilled with an empty owner, which no client can have, so nobody can reach
-- them through the API. The application refuses to open an account without an owner.

alter table account add column owner_id varchar(100) not null default '';
alter table account alter column owner_id drop default;
