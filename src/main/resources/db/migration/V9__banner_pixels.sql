-- Whether the desktop app shows a person's banner in pixels (workspace spec 0447). Off for everyone, until they turn
-- it on; the previous code never reads it, so it still runs on this schema.
alter table users add column banner_pixels boolean not null default false;
