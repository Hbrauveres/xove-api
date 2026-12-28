-- Rooms anyone creates, their members and their pictures (workspace spec 0169, ADR-0164).
-- Not the one room of the web app, which is only in memory. The previous code never reads these.

create table rooms (
    id              uuid primary key,
    -- known outside the API by its own random code, as people are
    code            varchar(8) not null unique check (code ~ '^[0-9A-HJKMNP-TV-Z]{8}$'),
    -- a person's name's rules and room: 2 to 32 characters as people see them
    name            varchar(128) not null,
    -- whether people can ask to join
    asking          boolean not null,
    -- the last picture's version, negative once it's removed: an address is never used twice
    picture_version int not null default 0,
    created_at      timestamptz not null
);

create table room_members (
    room_id   uuid not null references rooms (id) on delete cascade,
    user_id   uuid not null references users (id) on delete cascade,
    role      varchar(16) not null check (role in ('OWNER', 'MODERATOR', 'MEMBER')),
    -- this person's own mark on the room
    favorite  boolean not null default false,
    since     timestamptz not null,
    primary key (room_id, user_id)
);

-- Never two owners, even with two requests at the same moment.
create unique index one_owner_per_room on room_members (room_id) where role = 'OWNER';
create index room_members_by_person on room_members (user_id);

-- Already checked, cut and re-encoded by the API, as a profile's picture.
create table room_pictures (
    room_id       uuid primary key references rooms (id) on delete cascade,
    bytes         bytea not null,
    content_type  varchar(16) not null check (content_type in ('image/png', 'image/jpeg'))
);
