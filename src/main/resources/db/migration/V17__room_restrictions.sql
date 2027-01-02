-- What one of Xovê's admins keeps a whole room from, for a time or until it's lifted (workspace #452): one at a
-- time in each room. The previous code never reads it.

create table room_restrictions (
    room_id uuid primary key references rooms (id) on delete cascade,
    kind    text not null check (kind in ('SHARING', 'PEOPLE', 'CLOSED')),
    made_by uuid references users (id) on delete set null,
    made_at timestamptz not null,
    -- null: until it's lifted
    ends_at timestamptz,
    -- 1 to 200 characters as people see them, each up to 4 code points
    reason  varchar(800) not null
);
