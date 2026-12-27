-- The one-time codes that hand a sign-in from the browser to the desktop app (workspace spec 0398).
-- A code works for a minute. Its row goes with its first use, or when the next code is made. The previous code never reads it.
create table app_sign_ins (
    -- SHA-256 of the code: the code itself is only in the link
    code_hash  varchar(43) not null primary key,
    -- SHA-256 of the secret, which only the app has
    challenge  varchar(43) not null,
    -- The session that holds who signed in, until the app trades the code
    pending_id varchar(36) not null,
    -- Whether the account existed before: then the app asks "Is this you?"
    known      boolean not null,
    expires_at timestamptz not null
);

create index app_sign_ins_expires_at on app_sign_ins (expires_at);
