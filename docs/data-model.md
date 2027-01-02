# Data model

What the API keeps in PostgreSQL, how the tables relate, and how the schema changes without breaking the version that's running. What the API keeps in memory instead is in [Architecture](architecture.md#memory-and-the-database).

## The tables

```mermaid
erDiagram
  users ||--o{ access_requests : "asks (user_id)"
  users |o--o{ access_requests : "decides (decided_by)"
  users ||--o{ name_changes : "renamed"
  users ||--o{ profile_accounts : "finds me on"
  users ||--o{ profile_images : "picture, banner"
  users ||--o{ profile_originals : "the photos they were cut from"
  profile_originals |o--o{ profile_images : "cut from (original_id)"
  users ||--o{ profile_comments : "comments on my profile; comments I wrote"
  profile_comments |o--o{ profile_comments : "replies (reply_to)"
  users ||--o{ room_members : "in rooms"
  rooms ||--|{ room_members : "who is in it"
  room_members ||--o{ room_lives : "was live in it"
  room_members ||--o| person_room_days : "on how many days"
  users ||--o{ person_counts : "what they did, in all"
  users ||--o{ person_runs : "live or watching, in a row"
  users ||--o{ person_achievements : "earned"
  rooms ||--o| room_pictures : "its picture"
  rooms ||--o{ room_invites : "ways in"
  rooms ||--o{ room_asks : "who asks to join"
  users ||--o{ room_asks : "asks"
  rooms ||--o{ room_bans : "who can't come back"
  rooms ||--o{ room_time_outs : "who can't write, speak or share"
  rooms ||--o| room_restrictions : "what the whole room can't do"
  users ||--o{ room_bans : "banned; banned others (made_by)"
  users ||--o{ room_time_outs : "timed out; timed others out (made_by)"
  spring_session ||--o{ spring_session_attributes : "holds"

  users {
    uuid id PK "random; never leaves the API"
    varchar code UK "8 characters, the person outside the API"
    varchar email UK "lowercase"
    varchar name "2 to 32 characters, the person's own"
    varchar name_key "lowercase, no accents: for the search"
    varchar about "up to 160 characters"
    int picture_version "0: no picture"
    int banner_version "0: no banner"
    text banner_colours "the banner's colours, as JSON"
    varchar banner_shows "image, colours or none"
    boolean banner_pixels "the desktop app shows the banner in pixels"
    varchar avatar_url "Google's picture, for admins"
    varchar google_subject UK "Google's stable id"
    varchar status "NONE, PENDING, MEMBER, DECLINED"
    timestamptz created_at "the profile shows its day as joined"
    boolean comments_on "the owner's switch; on by default"
    timestamptz set_up_at "when Set up your profile was done; empty while to do"
  }
  access_requests {
    uuid id PK
    uuid user_id FK
    varchar message "up to 500 characters"
    varchar status "PENDING, APPROVED, DECLINED"
    timestamptz created_at
    timestamptz decided_at
    uuid decided_by FK "the admin"
  }
  name_changes {
    uuid id PK
    uuid user_id FK
    varchar name "the name before the change"
    timestamptz changed_at
    boolean hidden "hidden from everyone but admins"
  }
  profile_accounts {
    uuid user_id PK, FK
    varchar network PK "X, INSTAGRAM, … BLUESKY"
    varchar handle
    varchar url "https only, or null"
    smallint position "the owner's order"
  }
  profile_comments {
    uuid id PK "random; never leaves the API"
    varchar code UK "8 characters, the comment outside the API"
    uuid profile_user_id FK "whose profile"
    uuid author_user_id FK "who wrote it"
    uuid reply_to FK "the comment it answers, or null"
    varchar body "1 to 500 characters"
    timestamptz created_at
  }
  profile_images {
    uuid user_id PK, FK
    varchar kind PK "PICTURE, BANNER"
    bytea bytes "re-encoded by the API"
    varchar content_type "image/png, image/jpeg"
    uuid original_id FK "the original it was cut from, or null"
    int original_version "the image's version then"
  }
  profile_originals {
    uuid id PK
    varchar code UK "8 characters, the original outside the API"
    uuid user_id FK "whose"
    varchar kind "PICTURE, BANNER"
    bytea bytes "the photo, redrawn at its own size"
    int width
    int height
    int crop_x "the last crop, in the photo's pixels"
    int crop_y
    int crop_w
    int crop_h
    bytea cut "the last cut, for small copies"
    int cut_version "in the cut's address"
    timestamptz used_at "the list's order, newest first"
  }
  rooms {
    uuid id PK "random; never leaves the API"
    varchar code UK "8 characters, the room outside the API"
    varchar name "2 to 32 characters"
    boolean asking "whether people can ask to join"
    varchar description "up to 80 characters, or null"
    varchar voice "EVERYONE, STREAMS or NOBODY may speak"
    int picture_version "in the picture's address; negative once removed"
    timestamptz created_at
  }
  room_members {
    uuid room_id PK, FK
    uuid user_id PK, FK
    varchar role "OWNER, MODERATOR, MEMBER"
    boolean favorite "this person's own mark"
    timestamptz since "when they came in for good"
  }
  room_pictures {
    uuid room_id PK, FK
    bytea bytes "re-encoded by the API"
    varchar content_type "image/png, image/jpeg"
  }
  room_lives {
    uuid room_id PK, FK
    uuid user_id PK, FK
    timestamptz started_at PK
    timestamptz ended_at
  }
  person_counts {
    uuid user_id PK, FK
    varchar what PK "STREAMED, WATCHED, STREAMS, MESSAGES…"
    bigint amount "a total, or the most so far; time in milliseconds"
    date last_day "of what counts once a day"
  }
  person_runs {
    uuid user_id PK, FK
    varchar what PK "LIVE, WATCHING"
    bigint millis "without its gaps"
    timestamptz seen_at
    boolean watched "someone watched during it"
  }
  person_room_days {
    uuid room_id PK, FK
    uuid user_id PK, FK
    int days
    date last_day
  }
  person_achievements {
    uuid user_id PK, FK
    varchar what PK
    timestamptz earned_at
  }
  room_invites {
    uuid id PK
    varchar code UK "8 characters"
    uuid room_id FK
    uuid made_by FK
    timestamptz made_at
    timestamptz ends_at "an hour, a day or a week later"
    timestamptz revoked_at
    uuid used_by FK "who came in with it"
    timestamptz used_at
    uuid held_by FK "whoever sent it with their request for access, until it's decided"
  }
  room_asks {
    uuid room_id PK, FK
    uuid user_id PK, FK
    varchar message "optional, up to 500"
    timestamptz asked_at
    timestamptz turned_away_at "kept for a day after a no"
  }
  room_bans {
    uuid room_id PK, FK
    uuid user_id PK, FK
    uuid made_by FK "or null"
    timestamptz made_at
    varchar reason "up to 200 characters, or null"
    timestamptz seen_at "when their app showed it, or null"
  }
  room_restrictions {
    uuid room_id PK, FK
    text kind "SHARING, PEOPLE or CLOSED"
    uuid made_by FK "or null"
    timestamptz made_at
    timestamptz ends_at "or null, until it's lifted"
    varchar reason "up to 200 characters"
  }
  room_time_outs {
    uuid room_id PK, FK
    uuid user_id PK, FK
    uuid made_by FK "or null"
    timestamptz made_at
    timestamptz ends_at "over at this time, whether or not the row is still there"
    varchar reason "up to 200 characters, or null"
  }
  spring_session {
    char primary_id PK
    char session_id UK
    bigint creation_time
    bigint last_access_time
    int max_inactive_interval
    bigint expiry_time
    varchar principal_name "Google's id of the account"
  }
  spring_session_attributes {
    char session_primary_id PK, FK
    varchar attribute_name PK
    bytea attribute_bytes
  }
  app_sign_ins {
    varchar code_hash PK "SHA-256 of the one-time code"
    varchar challenge "SHA-256 of the app's secret"
    varchar pending_id "the session of the sign-in under way"
    boolean known "the account existed before"
    timestamptz expires_at "a minute after it was made"
  }
```

| Table | Holds | From |
| --- | --- | --- |
| `users` | Everyone who ever signed in, their status (`NONE`: signed in, never asked; `PENDING`, `MEMBER`, `DECLINED`), their code and their profile, with the banner's colours (a type and 1 to 3 colours, as JSON, checked by the API) what the banner shows, and whether the desktop app shows it in pixels | `V1`; `google_subject` in `V2`; UUIDs, the code and the profile in `V3`; the banner's colours in `V5`; `set_up_at` (when "Set up your profile" was done; filled for the members of the day) in `V7`; `banner_pixels` (off for everyone until they turn it on) in `V9` |
| `access_requests` | Each request to get in, with its optional message and who decided it, when | `V1`; UUIDs in `V3` |
| `name_changes` | Every rename: the name before it, when, and whether its owner hid it. Both the previous names and the rename limit read it | `V3` |
| `profile_accounts` | "Find me on": up to 8 accounts on other networks, one per network, in the owner's order | `V3` |
| `profile_comments` | Comments on profiles, and replies one level deep (a reply always points at a comment that answers nothing). The owner's switch is `users.comments_on`: off hides them, without deleting | `V4` |
| `profile_images` | The picture and the banner, as the API re-encoded them; their versions are on `users`, so the room and `/api/me` read them without another query. Each points at the original it was cut from, with the version it was cut at: a link from another version (an older API saved an image after a rollback) is ignored | `V3`; the link in `V6` |
| `profile_originals` | The photos the pictures and banners were cut from, each with its last crop and last cut, at most six of each kind per person, newest first by `used_at`; only their owner gets them. The images saved before `V6` became their own originals, cropped whole | `V6` |
| `rooms` | The rooms people create. What goes on inside one isn't here | `V10`, `V12` (`voice`), `V13` (`description`) |
| `room_members` | Who is in each room, with their role, since when, and whether it's a favorite of theirs. The owner is a row like any other | `V10` |
| `room_pictures` | Each room's picture, as the API re-encoded it; the photo it was cut from isn't kept | `V10` |
| `room_lives` | When each person was live in each room, for 14 days and at most the last 200 of a room. Who joined isn't here: it's `room_members.since` | `V15` |
| `person_counts` | What each person did in the rooms people create, one row for each thing counted (`Count`): only totals, or the most there has been | `V16` |
| `person_runs` | How long each person's time live, and watching, is so far, or was the last time: it goes on after a gap of up to 5 minutes, so also after a restart of the API | `V16` |
| `person_room_days` | On how many days each person was in each room, by the day where they were. Never given out | `V16` |
| `person_achievements` | What each person earned (`Achievement`), and when. It stays, whatever the counts do. `V19` wrote what rooms, invites and comments had earned already, with the day it happened (the day it ran, for being a moderator) | `V16`, `V19` |
| `room_invites` | Ways into a room, each for one person. What became of one is read from its dates and people, never kept apart | `V11` |
| `room_asks` | Who asked to join a room by its fixed link. Let in, theirs is deleted; turned away, it stays, and asking again a day later writes over it | `V11` |
| `room_bans` | Who can't come back into a room, and when their app showed them that. Unbanning deletes the row | `V14`, `V18` |
| `room_time_outs` | Who can't write, speak or share in a room, and until when. It follows the person and not their membership, so leaving and coming back doesn't end it. The row goes when it ends | `V14` |
| `room_restrictions` | What an admin of Xovê keeps a whole room from, one thing at a time, and until when. It's over at its end by the clock, and then the row goes | `V17` |
| `spring_session`, `spring_session_attributes` | Server-side sessions, in [Spring Session JDBC](https://docs.spring.io/spring-session/reference/)'s official schema | `V2` |
| `app_sign_ins` | The one-time codes that hand a sign-in from the browser to the desktop app ([Security](security.md#signing-in-to-the-desktop-app)). A row goes with its first use; the ones that ran out go when the next is made | `V8` |

**Ids and codes.** Every id is a random version-4 UUID: nothing can be counted or told in order from it, and it never leaves the API. Outside, a person is their **code**: 8 characters of Crockford's base32 (no I, L, O or U), random and unrelated to the id, stored in capitals without the hyphen and written `K7Q4-M2XP`. It's given once and never changes. The API draws a new one with `SecureRandom` and checks no one has it before the insert; the unique index is the last word. Looking a code up uses that index (`CodeLookupTest` checks the plan).

**The name is the person's own.** A new account takes Google's name once ("Member" if it has none or it breaks the name rules); signing in again never changes it. `name_key` is kept by the API on every rename, for the search, with an index for "starts with".

**Why `google_subject`.** People sign in with Google, and an email can change; Google's `sub` can't. The user is found by `google_subject`, or else by email, and the Google account is then linked to that user (`UserService.recordGoogleLogin`). The email fallback is meant for accounts created before `V2`, but it runs for any Google account the API doesn't know yet ([Security](security.md#known-trust-boundaries)).

**Why sessions in the database.** Removing a member deletes their sessions by `principal_name`, so they're signed out everywhere at once ([Security](security.md#sessions)). A restart or a deploy signs nobody out. A session also keeps, as attributes, where a Google sign-in comes back to (`xove.signInReturn`), the "Is this you?" mark (`xove.confirm`) and the time of the last visit (`xove.lastVisitAt`) ([Security](security.md#signing-in-with-google)).

## What the database guarantees itself

The code checks these too, but the database is the last word, even with two requests at the same moment:

| Rule | How |
| --- | --- |
| One account per email | `users.email` is `unique`; emails are stored lowercase (`User.normalizeEmail`) |
| One account per Google account | `users.google_subject` is `unique` |
| **At most one pending request per user** | A partial unique index: `one_pending_request_per_user on access_requests (user_id) where status = 'PENDING'`. Declined or approved requests don't count, so a declined person can ask again |
| Only known statuses | `check (status in (…))` on both tables |
| A banner shows only a picture or colours | `check (banner_shows in ('image', 'colours'))`; empty when nothing was chosen |
| **Never two owners in a room** | A partial unique index: `one_owner_per_room on room_members (room_id) where role = 'OWNER'`. That there's always one is the code's part: every change to who is in a room locks its row first (`RoomRepository.hold`) |
| A room's members and picture go with it | `room_members.room_id` and `room_pictures.room_id`, `on delete cascade` |
| **When someone was live goes with them as they leave the room**, or with the room | `room_lives (room_id, user_id)` references `room_members`, `on delete cascade` |
| What someone did goes with them, and the days in a room as they leave it | `person_counts`, `person_runs` and `person_achievements`: `user_id`, `on delete cascade`; `person_room_days (room_id, user_id)` references `room_members`, `on delete cascade`. Taken out of Xovê, the code deletes all four |
| A room's and a person's bans and time-outs go with them; those they made stay, with nobody's name | `room_bans` and `room_time_outs`: `room_id` and `user_id` `on delete cascade`, `made_by` `on delete set null` |
| A room's restriction goes with it, and stays when the admin who made it goes | `room_restrictions`: `room_id` `on delete cascade`, `made_by` `on delete set null` |
| A user's requests go with them | `access_requests.user_id … on delete cascade` |
| **One code per person, and only letters of the alphabet** | `users.code` is `unique`, with a `check` on `^[0-9A-HJKMNP-TV-Z]{8}$` |
| One account per network, `https` links only | `profile_accounts`' key is `(user_id, network)`; a `check` on `url` |
| A person's names, accounts and images go with them | `… on delete cascade` on each |
| A comment's replies go with it; comments go with the profile's owner and with their author | `profile_comments`' three keys are `on delete cascade` |
| One code per comment, from the same alphabet | `profile_comments.code` is `unique`, with the same `check` |

`PersistenceTest` checks the email and code rules and the pending-request index against a real PostgreSQL: lowercase emails, duplicate emails and codes refused, a code outside the alphabet refused, a second pending request refused, a new one allowed after a decline ([Testing](testing.md#persistence-tests)).

## Migrations

The schema is created and changed only by [Flyway](https://documentation.red-gate.com/flyway) migrations, in `src/main/resources/db/migration/`, applied in order (`V1__…`, `V2__…`) when the API starts. Hibernate only checks that the entities match the tables (`ddl-auto: validate`); it never changes them.

**Two rules:**

1. **A migration that already ran is never edited.** Flyway records a checksum of each one it applied, and refuses to start if a file changed. A fix is a new migration.
2. **A new migration works with the previous version of the code.** A rollback puts the old code back but leaves the database as the new version left it, and during a deploy the old and new versions run side by side for a moment against the same database. So a migration only adds: a new table, a nullable column or one with a default, an index. Anything that would break the old code is split over several releases.

**Example: renaming `users.name` to `display_name`.** Done in one migration, the old code would fail the moment it ran (`ddl-auto: validate` finds no `name`). Instead:

| Release | Migration | Code |
| --- | --- | --- |
| 1 | `V3`: add `display_name`, copy `name` into it | Writes both columns, reads `display_name` and falls back to `name` when it's empty |
| 2 | `V4`: copy `name` into `display_name` again where it's empty | Writes and reads only `display_name`; the entity no longer maps `name` |
| 3 | `V5`: drop `name` | — |

Release 1 falls back to `name`, and release 2 copies again, because the old code keeps writing only `name` while both versions run during the deploy, or after a rollback of release 1.

After each release, the previous one still works against the database, so any one of them can be rolled back. This is often called *expand and contract*.

**While Xovê is in development, a migration may break this rule** when the change is worth it, and says so. `V3` does: it turns every id into a UUID and drops the counting ones, so no earlier version of the API runs on the database after it. A problem after `V3` is fixed forward with a new migration, never by going back. `MigrationTest` runs `V1` and `V2` on a fresh database, adds rows shaped like today's, then runs `V3` and checks every person and request kept their data and links.
