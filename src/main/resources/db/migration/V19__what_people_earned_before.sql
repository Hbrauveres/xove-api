-- What people had already earned by what the database has (workspace #476, ADR-0172), with the day it happened where
-- that's known. From here on the API writes each one as it happens. The previous code never reads it.

-- Who made each room: its owner comes into it as it's made. A room's maker who left it isn't known.
insert into person_achievements (user_id, what, earned_at)
select m.user_id, 'ROOM_BUILDER', min(r.created_at)
from rooms r join room_members m on m.room_id = r.id and m.since < r.created_at + interval '1 second'
    join users u on u.id = m.user_id and u.status = 'MEMBER'
group by m.user_id
on conflict do nothing;

-- The day the fifth of the rooms they're in now came.
insert into person_achievements (user_id, what, earned_at)
select user_id, 'NEIGHBOUR', since
from (select m.user_id, m.since, row_number() over (partition by m.user_id order by m.since, m.room_id) as nth
      from room_members m join users u on u.id = m.user_id and u.status = 'MEMBER') each_room
where nth = 5
on conflict do nothing;

-- Since when is never kept for a role, so it's today.
insert into person_achievements (user_id, what, earned_at)
select distinct m.user_id, 'TRUSTED', now()
from room_members m join users u on u.id = m.user_id and u.status = 'MEMBER'
where m.role = 'MODERATOR'
on conflict do nothing;

-- The tenth different person who came in with an invite of theirs, since they were last let into Xovê.
insert into person_achievements (user_id, what, earned_at)
select made_by, 'HOST', happened_at
from (select made_by, happened_at, row_number() over (partition by made_by order by happened_at, used_by) as nth
      from (select i.made_by, i.used_by, min(i.used_at) as happened_at
            from room_invites i join users u on u.id = i.made_by and u.status = 'MEMBER'
            where i.used_by <> i.made_by
              and i.used_at >= (select coalesce(max(decided_at), '-infinity') from access_requests
                                where user_id = i.made_by and status = 'APPROVED')
            group by i.made_by, i.used_by) each_person) in_order
where nth = 10
on conflict do nothing;

-- The same with the tenth different person whose profile they commented on.
insert into person_achievements (user_id, what, earned_at)
select author_user_id, 'WELL_WISHER', happened_at
from (select author_user_id, happened_at,
             row_number() over (partition by author_user_id order by happened_at, profile_user_id) as nth
      from (select c.author_user_id, c.profile_user_id, min(c.created_at) as happened_at
            from profile_comments c join users u on u.id = c.author_user_id and u.status = 'MEMBER'
            where c.profile_user_id <> c.author_user_id
              and c.created_at >= (select coalesce(max(decided_at), '-infinity') from access_requests
                                   where user_id = c.author_user_id and status = 'APPROVED')
            group by c.author_user_id, c.profile_user_id) each_person) in_order
where nth = 10
on conflict do nothing;
