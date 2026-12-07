-- Validates the constraints V11 added NOT VALID. Validation scans the existing rows under a SHARE UPDATE EXCLUSIVE
-- lock, so reads and writes carry on meanwhile; a separate migration, so it runs after V11's locks are released.
set local lock_timeout = '5s';

alter table account validate constraint account_pending_non_negative;
alter table account validate constraint customer_available_non_negative;
alter table transfer validate constraint transfer_type_known;
alter table transfer validate constraint transfer_pending_expires;
alter table transfer validate constraint transfer_resolution_references_pending;
alter table transfer validate constraint transfer_pending_fk;
