-- What each person did in the rooms people create, for the statistics and achievements on their profile
-- (workspace #476, ADR-0172). Only totals: never with whom, who was watched, or what was written. Nothing gives
-- them out yet. The previous code never reads these.

-- A total, or the most there has been so far. Time is in milliseconds.
create table person_counts (
    user_id  uuid not null references users (id) on delete cascade,
    what     varchar(32) not null,
    amount   bigint not null check (amount >= 0),
    -- of what counts once a day: the last day that did
    last_day date,
    primary key (user_id, what)
);

-- The time in a row someone is on, or was on last: it goes on after a short gap, a restart of the API's too.
create table person_runs (
    user_id uuid not null references users (id) on delete cascade,
    what    varchar(16) not null check (what in ('LIVE', 'WATCHING')),
    millis  bigint not null check (millis >= 0),
    seen_at timestamptz not null,
    -- someone watched during it: it's one of their streams
    watched boolean not null,
    primary key (user_id, what)
);

-- On how many days each person was in each room. Never given out, and gone when they leave the room.
create table person_room_days (
    room_id  uuid not null,
    user_id  uuid not null,
    days     int not null check (days > 0),
    last_day date not null,
    primary key (room_id, user_id),
    foreign key (room_id, user_id) references room_members (room_id, user_id) on delete cascade
);
create index person_room_days_by_person on person_room_days (user_id);

-- What was earned stays earned.
create table person_achievements (
    user_id   uuid not null references users (id) on delete cascade,
    what      varchar(32) not null,
    earned_at timestamptz not null,
    primary key (user_id, what)
);
