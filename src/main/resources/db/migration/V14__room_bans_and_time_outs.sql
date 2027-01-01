-- Who may not come back to a room, and who may not write, speak or share in one for a while (workspace #104).
-- The previous code never reads these. Neither follows room_members: leaving a room and coming back ends nothing.

create table room_bans (
    room_id uuid not null references rooms (id) on delete cascade,
    user_id uuid not null references users (id) on delete cascade,
    made_by uuid references users (id) on delete set null,
    made_at timestamptz not null,
    -- 1 to 200 characters as people see them, each up to 4 code points; null: none was given
    reason  varchar(800),
    primary key (room_id, user_id)
);
create index room_bans_by_person on room_bans (user_id);

create table room_time_outs (
    room_id uuid not null references rooms (id) on delete cascade,
    user_id uuid not null references users (id) on delete cascade,
    made_by uuid references users (id) on delete set null,
    made_at timestamptz not null,
    ends_at timestamptz not null,
    reason  varchar(800),
    primary key (room_id, user_id)
);
create index room_time_outs_by_person on room_time_outs (user_id);
