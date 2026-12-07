-- Supports the scheduled purge of expired authorizations, which would otherwise scan the whole table.
create index oauth2_authorization_access_token_expires_at_idx on oauth2_authorization (access_token_expires_at);
