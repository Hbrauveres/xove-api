-- Room invites, and who asks to join a room by its fixed link (workspace spec 0449).
-- The previous code never reads these.

create table room_invites (
    id         uuid primary key,
    code       varchar(8) not null unique check (code ~ '^[0-9A-HJKMNP-TV-Z]{8}$'),
    room_id    uuid not null references rooms (id) on delete cascade,
    made_by    uuid references users (id) on delete set null,
    made_at    timestamptz not null,
    ends_at    timestamptz not null,
    revoked_at timestamptz,
    -- whoever came in with it: only one person ever does
    used_by    uuid references users (id) on delete set null,
    used_at    timestamptz,
    -- whoever sent it with their request for access, until an admin decides
    held_by    uuid references users (id) on delete set null
);

create index room_invites_by_room on room_invites (room_id);
-- A person waits with one invite.
create unique index one_invite_per_request on room_invites (held_by) where held_by is not null;

create table room_asks (
    room_id        uuid not null references rooms (id) on delete cascade,
    user_id        uuid not null references users (id) on delete cascade,
    message        varchar(500),
    asked_at       timestamptz not null,
    -- kept for a day after a no, so they can't ask again at once
    turned_away_at timestamptz,
    primary key (room_id, user_id)
);
create index room_asks_by_person on room_asks (user_id);
