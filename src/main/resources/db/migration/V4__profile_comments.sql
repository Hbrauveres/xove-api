-- Comments on profiles (workspace spec 0283), and each owner's switch for them.
-- The previous code ignores both, so it still runs on this schema.

-- On by default; turned off, a profile's comments are hidden, not deleted.
alter table users add column comments_on boolean not null default true;

-- One comment, or a reply under one, known outside the API by its own random code (as people are:
-- no id leaves the API) (one level: a reply always points at a comment that
-- answers nothing). The text is 1 to 500 characters as people see them; a character can be
-- several code points (an emoji such as 👩‍💻 is 3) and Postgres counts code points, so the
-- column holds 4 per character, as names and About do (V3). Deleting a comment, or either
-- person, takes its replies with it.
create table profile_comments (
    id              uuid primary key,
    code            varchar(8) not null unique check (code ~ '^[0-9A-HJKMNP-TV-Z]{8}$'),
    profile_user_id uuid not null references users (id) on delete cascade,
    author_user_id  uuid not null references users (id) on delete cascade,
    reply_to        uuid references profile_comments (id) on delete cascade,
    body            varchar(2000) not null,
    created_at      timestamptz not null
);

create index profile_comments_profile on profile_comments (profile_user_id, created_at);
create index profile_comments_author on profile_comments (author_user_id);
create index profile_comments_reply_to on profile_comments (reply_to);
