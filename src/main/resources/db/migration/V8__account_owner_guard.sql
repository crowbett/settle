-- The owner is guarded here as well as in the application: no account is opened without one, and no account changes
-- hands. A trigger, not a check constraint, because accounts V5 backfilled with an empty owner still have their
-- balance updated when they are credited, and a NOT VALID check would reject those updates too.
set local lock_timeout = '5s';

create function assert_account_owner() returns trigger language plpgsql as $$
begin
    if new.owner_id = '' then
        raise exception 'account % has no owner', new.id using errcode = 'check_violation';
    end if;
    if tg_op = 'UPDATE' and new.owner_id <> old.owner_id then
        raise exception 'account % cannot change owner', new.id using errcode = 'restrict_violation';
    end if;
    return new;
end;
$$;

create trigger account_owner_guard before insert or update of owner_id on account
    for each row execute function assert_account_owner();
