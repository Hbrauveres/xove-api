-- Random ids, a public code per person, and profiles.
-- This migration can't run backwards and the previous code can't run on it (ADR-0120).

-- 1. A code for every person: 8 characters of Crockford's base32, drawn from
--    gen_random_uuid()'s strong random bytes (32 divides 256, so every letter is as likely;
--    bytes 6 and 8 hold the UUID's version and variant, so they're skipped).
alter table users add column code varchar(8);

do $$
declare
    alphabet constant text := '0123456789ABCDEFGHJKMNPQRSTVWXYZ';
    picks constant int[] := array[0, 1, 2, 3, 4, 5, 7, 9];
    person record;
    bytes bytea;
    drawn text;
    i int;
begin
    for person in select id from users loop
        loop
            bytes := uuid_send(gen_random_uuid());
            drawn := '';
            foreach i in array picks loop
                drawn := drawn || substr(alphabet, get_byte(bytes, i) % 32 + 1, 1);
            end loop;
            exit when not exists (select 1 from users where code = drawn);
        end loop;
        update users set code = drawn where id = person.id;
    end loop;
end $$;

alter table users alter column code set not null;
alter table users add constraint users_code_unique unique (code);
alter table users add constraint users_code_alphabet check (code ~ '^[0-9A-HJKMNP-TV-Z]{8}$');

-- 2. Random ids in place of the counting ones, references carried over.
alter table users add column new_id uuid not null default gen_random_uuid();
alter table access_requests add column new_id uuid not null default gen_random_uuid();
alter table access_requests add column new_user_id uuid;
alter table access_requests add column new_decided_by uuid;

update access_requests a set new_user_id = u.new_id from users u where u.id = a.user_id;
update access_requests a set new_decided_by = u.new_id from users u where u.id = a.decided_by;

drop index one_pending_request_per_user;
alter table access_requests drop column user_id;
alter table access_requests drop column decided_by;
alter table access_requests drop column id;
alter table users drop column id;

alter table users rename column new_id to id;
alter table users alter column id drop default;
alter table users add primary key (id);

alter table access_requests rename column new_id to id;
alter table access_requests rename column new_user_id to user_id;
alter table access_requests rename column new_decided_by to decided_by;
alter table access_requests alter column id drop default;
alter table access_requests alter column user_id set not null;
alter table access_requests add primary key (id);
alter table access_requests add constraint access_requests_user_fk
    foreign key (user_id) references users (id) on delete cascade;
alter table access_requests add constraint access_requests_decided_by_fk
    foreign key (decided_by) references users (id) on delete set null;

create unique index one_pending_request_per_user
    on access_requests (user_id) where status = 'PENDING';
create index access_requests_user on access_requests (user_id);
create index access_requests_decided_by on access_requests (decided_by);

-- 3. The profile: a name of 2 to 32 characters (every account has one), its search key,
--    and an About. A character as people see it can be several code points (an emoji such
--    as 👩‍💻 is 3), and Postgres counts code points: each column holds 4 per character, the cap
--    the API also keeps.
update users set name = 'Member' where name is null or length(btrim(name)) < 2;
update users set name = left(btrim(name), 32);
alter table users alter column name type varchar(128);
alter table users alter column name set not null;

-- lowercase, accents taken off, as the API makes it from now on (its letters split from their
-- marks, the marks dropped); as long as the split makes it
alter table users add column name_key text;
update users set name_key = lower(regexp_replace(normalize(name, NFD),
    '[\u0300-\u036F\u1AB0-\u1AFF\u1DC0-\u1DFF\u20D0-\u20FF\uFE20-\uFE2F]', '', 'g'));
alter table users alter column name_key set not null;
create index users_name_key on users (name_key text_pattern_ops);

alter table users add column about varchar(640);

-- each image's version, 0 when there's none: a new image gets a new address
alter table users add column picture_version int not null default 0;
alter table users add column banner_version int not null default 0;

-- every change of name, newest last; hidden ones stay for admins
create table name_changes (
    id          uuid primary key,
    user_id     uuid not null references users (id) on delete cascade,
    name        varchar(128) not null,
    changed_at  timestamptz not null,
    hidden      boolean not null default false
);
create index name_changes_by_person on name_changes (user_id, changed_at desc);

-- "Find me on": one account per network, in the owner's order
create table profile_accounts (
    user_id   uuid not null references users (id) on delete cascade,
    network   varchar(16) not null check (network in ('X', 'INSTAGRAM', 'TIKTOK', 'YOUTUBE', 'TWITCH',
              'DISCORD', 'STEAM', 'XBOX', 'PLAYSTATION', 'GITHUB', 'REDDIT', 'BLUESKY')),
    handle    varchar(256) not null,
    url       varchar(512) check (url is null or url like 'https://%'),
    position  smallint not null,
    primary key (user_id, network)
);

-- the picture and the banner, already checked and re-encoded by the API
create table profile_images (
    user_id       uuid not null references users (id) on delete cascade,
    kind          varchar(8) not null check (kind in ('PICTURE', 'BANNER')),
    bytes         bytea not null,
    content_type  varchar(16) not null check (content_type in ('image/png', 'image/jpeg')),
    primary key (user_id, kind)
);
