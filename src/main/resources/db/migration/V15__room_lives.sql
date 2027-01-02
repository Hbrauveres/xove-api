-- When people were live in the rooms people create, for Home's "Earlier" (workspace #455). Two weeks of it, at
-- most 200 a room; who joined is read from room_members. The previous code never reads this.

create table room_lives (
    room_id    uuid not null,
    user_id    uuid not null,
    started_at timestamptz not null,
    ended_at   timestamptz not null check (ended_at >= started_at),
    primary key (room_id, user_id, started_at),
    -- Only of who is in the room: whoever leaves it, is taken out or is deleted takes theirs along, and so does
    -- a deleted room.
    foreign key (room_id, user_id) references room_members (room_id, user_id) on delete cascade
);
create index room_lives_by_room on room_lives (room_id, ended_at);
