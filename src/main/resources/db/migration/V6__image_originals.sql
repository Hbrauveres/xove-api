-- Each picture and banner keeps the photo it was cut from, its last crop and its last cut
-- (workspace spec 0312): up to six of each kind per person, newest first by when each was last used.
-- The previous code never reads them, so it still runs on this schema.
create table profile_originals (
    id            uuid primary key,
    -- known outside the API by its own random code, as people and comments are
    code          varchar(8) not null unique check (code ~ '^[0-9A-HJKMNP-TV-Z]{8}$'),
    user_id       uuid not null references users (id) on delete cascade,
    kind          varchar(8) not null check (kind in ('PICTURE', 'BANNER')),
    -- the photo, redrawn by the API at its own size (no metadata)
    bytes         bytea not null,
    content_type  varchar(16) not null check (content_type in ('image/png', 'image/jpeg')),
    width         int not null check (width > 0),
    height        int not null check (height > 0),
    -- the last crop, in the photo's pixels
    crop_x        int not null check (crop_x >= 0),
    crop_y        int not null check (crop_y >= 0),
    crop_w        int not null check (crop_w > 0),
    crop_h        int not null check (crop_h > 0),
    -- the last cut from that crop, for the small copies in "Recent"; its version is in its address
    cut           bytea not null,
    cut_type      varchar(16) not null check (cut_type in ('image/png', 'image/jpeg')),
    cut_version   int not null default 1,
    used_at       timestamptz not null
);
create index profile_originals_recent on profile_originals (user_id, kind, used_at desc);

-- Which original today's image was cut from, and the image's version then: an image saved by an
-- older API (after a rollback) has moved on to another version, so its stale link is ignored.
alter table profile_images add column original_id uuid references profile_originals (id) on delete set null;
alter table profile_images add column original_version int;

-- Every image saved before has no original: it becomes its own, cropped whole.
-- (its code: 8 hex digits of the md5 of a random UUID, in capitals: all in the codes' alphabet)
insert into profile_originals (id, code, user_id, kind, bytes, content_type, width, height,
                               crop_x, crop_y, crop_w, crop_h, cut, cut_type, used_at)
select gen_random_uuid(), upper(substr(md5(gen_random_uuid()::text), 1, 8)), user_id, kind, bytes, content_type,
       case kind when 'PICTURE' then 512 else 1500 end, case kind when 'PICTURE' then 512 else 500 end,
       0, 0, case kind when 'PICTURE' then 512 else 1500 end, case kind when 'PICTURE' then 512 else 500 end,
       bytes, content_type, now()
from profile_images;

update profile_images i
set original_id = o.id,
    original_version = case i.kind when 'PICTURE' then u.picture_version else u.banner_version end
from profile_originals o, users u
where o.user_id = i.user_id and o.kind = i.kind and u.id = i.user_id;
