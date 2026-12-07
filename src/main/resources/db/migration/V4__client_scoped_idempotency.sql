-- Idempotency keys are scoped per client: two clients may choose the same key without colliding, and one client can
-- never replay another's transfer. Transfers recorded before authentication existed are backfilled with an empty
-- client id, which no client can have; the NOT VALID check then holds every new row to a real one.

alter table transfer add column client_id varchar(100) not null default '';
alter table transfer alter column client_id drop default;
alter table transfer add constraint transfer_client_id_present check (client_id <> '') not valid;

alter table transfer drop constraint transfer_idempotency_key_key;
alter table transfer add constraint transfer_client_idempotency_key_key unique (client_id, idempotency_key);
