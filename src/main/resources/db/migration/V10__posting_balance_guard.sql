-- transfer_balanced checks a transfer only when the transfer row is inserted, so a posting appended to it in a later
-- transaction would unbalance the books unnoticed. Each posting now re-checks its transfer at commit as well, through
-- one shared rule.
set local lock_timeout = '5s';

create function assert_balanced(checked_transfer_id uuid) returns void language plpgsql as $$
begin
    if (select count(*) from posting where transfer_id = checked_transfer_id) < 2
       or (select sum(amount) from posting where transfer_id = checked_transfer_id) <> 0 then
        raise exception 'transfer % is not balanced', checked_transfer_id using errcode = 'check_violation';
    end if;
end
$$;

create or replace function assert_transfer_balanced() returns trigger language plpgsql as $$
begin
    perform assert_balanced(new.id);
    return null;
end
$$;

create function assert_posting_transfer_balanced() returns trigger language plpgsql as $$
begin
    perform assert_balanced(new.transfer_id);
    return null;
end
$$;

create constraint trigger posting_balanced
    after insert on posting
    deferrable initially deferred
    for each row execute function assert_posting_transfer_balanced();
