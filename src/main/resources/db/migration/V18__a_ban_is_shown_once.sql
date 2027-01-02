-- When the app of who was banned showed it to them; null: not yet, so it's told as their app connects (workspace
-- #452). Those from before this count as shown. The previous code never reads it, and leaves it null.

alter table room_bans add column seen_at timestamptz;
update room_bans set seen_at = made_at;
