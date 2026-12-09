-- When a person finished "Set up your profile", the first step before the room (workspace spec 0296).
-- Today's members never take it, so they count as done; anyone else (still waiting, or new) takes it
-- once they're a member. The previous code never reads it, so it still runs on this schema.
alter table users add column set_up_at timestamptz;

update users set set_up_at = now() where status = 'MEMBER';
