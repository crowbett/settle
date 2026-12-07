-- Each pending transfer can be resolved once: a racing post and void, or a post and the expiry job, cannot both commit.
-- Built CONCURRENTLY so transfers keep flowing; Flyway runs both statements outside a transaction. A failed build leaves
-- an INVALID index and a failed row in flyway_schema_history: run flyway repair (or delete that row) and restart, and
-- the first statement drops the invalid index before the rebuild.
drop index concurrently if exists transfer_pending_id_key;
create unique index concurrently transfer_pending_id_key on transfer (pending_id) where pending_id is not null;
