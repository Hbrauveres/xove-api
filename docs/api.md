# API

How to call the API, and where its exact description is. Every endpoint, its parameters, its request and response bodies, who may call it and its errors are in **[`openapi.json`](openapi.json)**, an OpenAPI 3.1 description generated from the controllers. A test fails when the file and the code differ ([Testing](testing.md#the-description-matches-the-code)), so it's always current.

## Every call

- **Same origin, under `/api`.** The web app and the API share one address; nothing else calls the API except LiveKit's webhook.
- **Signed in with a cookie.** Signing in with Google sets the `XOVE_SESSION` cookie; every call but the health check, sign-in and the webhook needs it. Without it: 401.
- **CSRF on every change.** `GET /api/me` (among others) sets a readable `XSRF-TOKEN` cookie; every `POST`, `PUT` and `DELETE` sends its value back in the `X-XSRF-TOKEN` header. Without it: 403 ([Security](security.md#csrf)).
- **Who may call it** is each operation's description: signed in, members, members with a seat, the stream's own person, admins. The wrong person gets 403.
- **Errors** from the API's own rules are RFC 9457 problem details (`application/problem+json`): `status`, `title`, a `detail` for the person, and sometimes a `reason` for the web app (`"full"` when every stream place is taken). A malformed body or path value gets 400 the same way. Spring Security's answers are plainer: 401 (signed out) has no body, and a 403 for a missing CSRF token or a non-admin calling an admin endpoint has Spring's error body; a non-member calling a member endpoint gets problem details.
- **Changes come as events, not polls.** Each open page holds one event stream (`GET /api/events`): a snapshot, then every change it may see, the moment it happens. The events, their audiences and their data are in [Events](events.md).
- **Changes are additive:** new fields and endpoints are fine; renaming or removing one takes a release where both exist, since the web app and the API are released separately. The web app ignores fields it doesn't know.

## Requests that arrive late

A request can be done long after an app gave up on it, and undo what the person chose since. So `enter`, `accept` and `exit` of a room people create take an optional header:

`X-Xove-Move: <app> <number> <seen>`

- `app`: a random word this run of the app made when it opened, 8 to 43 letters, digits, `-` or `_`;
- `number`: grows with each of these requests;
- `seen`: the newest moment the app had been told when the person chose this, from `moved` or `started` in [its events](events.md#the-desktop-apps-stream) or `X-Xove-Moved` in an answer.

The answer then has `X-Xove-Moved`: when this person last went into or out of a room, by the API's own count, which never goes back.

- **A request older than the person's last choice gets 412** and nothing is done. Of one app, the lower number is older. Between two apps, the older one is the one that didn't know of the other's move. Going out undoes only going in, so it's too old only when the person went in after it.
- **The same request twice is done once**, and the second gets the current answer.
- **Asked before the API restarted**, going in is too old. Its 412 has when the API started, so an app that still wants it asks again with that.
- **Without the header nothing changes:** the request is done as it comes, never gets 412, and its answer has no new header. It still counts as a move, by an app with no name.
- **Written any other way:** 400.

## The chat

`POST /api/rooms/{room}/messages` with `{ "text": "oi", "mark": "k3J9_xQ2" }` writes to everyone with a seat in the room. They get it as [`message.sent`](events.md#every-event), me too; the answer is the message's own code and when: `{ "message": "7QK2M4XP", "at": "…" }`. There's nothing to read later: the API only [remembers a while](architecture.md#memory-and-the-database) how the last messages start, so that they can be answered, reacted to and deleted.

- **The text** is 1 to 500 characters, as people see them, in up to 10 lines. Spaces around it go, runs of spaces become one, and so do empty lines in a row; what can't be seen (control and direction-changing characters) is taken out. Links, `<` and `>` are plain text: an app never reads it as markup.
- **`mark`** is optional: my app's own random word for this message, 8 to 43 letters, digits, `-` or `_`. Only my own apps get it back. Sent again within a minute, to the same room, it's the same message: the same answer, and nobody is told twice. So a request with no answer can be made again.
- **5 messages in 5 seconds** for each person. Then 429, with `Retry-After` in seconds and `retryAt`; that one wasn't sent.
- **`answers`** is optional: the code of the message this one answers. `message.sent` then has `answers: { message, code, name, text }`: whose it was and its first 200 characters in one line, given by the API, never by the app. 422 when that message was deleted or is no longer known.

**A reaction:** `PUT /api/rooms/{room}/messages/{message}/reactions` with `{ "emoji": "👍", "on": true }` adds mine, and `false` takes it away: 204, also when it was already so. Everyone in the room gets all the message's reactions as `message.reacted`.

- **`emoji`** is exactly one: a flag, a skin tone, a family or a keycap is one; a digit, a letter or two emojis aren't (422). It comes back always written the same way, `❤` as `❤️`, so an app compares it with what the event says, not with what it sent.
- **20 different ones** on a message at most (422), and **20 times in 10 seconds** for each person, then 429 as above. One that's refused doesn't count; one that was already so does.

**Deleting:** `DELETE /api/rooms/{room}/messages/{message}`: 204, also when it was deleted already. Mine always; someone else's only for the room's owner, and for a Moderator when a Member wrote it (403 otherwise). Who is no longer in the room counts as a Member. Everyone in the room gets `message.deleted`.

**Who is writing:** `PUT /api/rooms/{room}/typing` with `{ "on": true }` says that I'm writing, and `false` that I stopped: 204. Everyone else in the room gets `person.typing`, each time. An app says it again every few seconds while the person writes; sending the message ends it, with no `false` after it. 10 times in 10 seconds for each person, a count of its own, then 429 as above.

**What the API no longer knows** answers 404 to a reaction or a deletion: a message older than the room's last 500 or than 12 hours, or from before the room emptied or the API restarted. A deleted one answers 404 to a reaction.

## Muting, stopping, disconnecting, timing out and banning

A room's owner may do these to anyone in it, a moderator only to members, and nobody to themselves: 403. Someone who isn't a member of the room is 404. None of them takes a seat. An admin of Xovê may also stop streams and disconnect, anyone, in a room they're a member of: the room as they see it has `admin: true`. None of these ever turns on a microphone, a sound, a screen or a camera: that's always its person's own doing.

- **A microphone turned off**, and the sound of a screen: for who has a seat in the room now (409 otherwise), and they may turn it on again. Their apps get `microphone.off` or `stream.muted` when it was on. Off already is fine, and then nothing comes.
- **A stopped stream** ends for everyone, and its person may share again. Their apps get `stream.ended` with `byModerator: true`, and then the same one everyone gets. The very track that was stopped isn't taken again: an app that registers it gets 409 with `reason: "stopped"`.
- **Several at once:** 1 to 20, 422 otherwise. Each is checked alone. Whom I can't act on is in `refused`, the rest happens, and who had just left, or what had just ended, is in neither:

  ```json
  { "stopped": [{ "code": "K7Q4M2XP", "kind": "screen" }], "refused": ["B2C3D4E5"] }
  ```

- **Disconnected** is out of the room now, and free to come back.
- **Timed out** is in the room, seeing and hearing, and nothing else, for 1 minute to 1 year (a day more is taken for a leap year, and half a minute for the way here and clocks that disagree). What they send into the video is cut and their streams end at once. Writing, reacting, saying that I'm writing and starting a stream answer 403, with why; deleting a message of their own doesn't:

  ```json
  { "status": 403, "detail": "You're timed out in this room.", "until": "2027-01-02T21:00:00Z", "reason": "spoilers" }
  ```

  It ends by itself at `until`, and they may send again what the room's `voice` allows, with nothing to ask for. Going out, leaving for good and coming back with an invite, or a ban in between, doesn't end it sooner; a member made a moderator, or anyone made the owner, is no longer timed out. The list has only those who are members now.
- **Banned** is out of the room and its members. An invite, the room's link and asking to join all answer 403, and their invites to it are revoked. The 403 says which room it was and why, and the picture's address answers them too:

  ```json
  { "status": 403, "detail": "You're banned from this room.", "banned": { "room": { "name": "Sofá", "picture": null }, "reason": "spoilers" } }
  ```

  Banning someone banned already changes nothing: the first reason stays. With `messages: true`, everything of theirs that the chat still knows is deleted, and everyone in the room gets `message.deleted` for each; who bans needs no seat for it. Unbanned, they're a stranger to the room, who can come in as anyone.

  They're told once, also when no app of theirs was open: the ban is in `bans` of every [snapshot](events.md#the-desktop-apps-stream) until their app says that it showed it (`PUT /api/me/bans/{room}/shown`). Unbanned before that, it's never shown.
- **`reason`** is one line of up to 200 characters, or nothing. Only its person and the room's owner and moderators can read it.

## What an admin of Xovê did

Where someone is told that it wasn't their choice, `byAdmin: true` says that an admin of Xovê did it, and never who:

- **In place of `byModerator`**, when an admin stopped my stream; and beside `disconnected`, when one put me out. An admin who also looks after the room, and may do it by that, does it as a moderator. The very track that was stopped isn't taken again either, also once a restriction is over.
- **In `room.updated`**, for everyone in a room an admin handed over, and **in `room.gone`**, for everyone in one an admin deleted.

## A restricted room

An admin of Xovê can restrict a whole room, one thing at a time: a new restriction replaces the one that's there. It lasts from 1 minute to 1 year, or until it's lifted (`until` null), and it needs a `reason`, 1 to 200 characters. What it refuses answers **423**:

```json
{ "status": 423, "detail": "This room is closed for now.", "restriction": { "kind": "closed", "until": "2027-01-02T21:00:00Z", "reason": "moving house" } }
```

| `kind` | At once | While it lasts |
|---|---|---|
| `sharing` | Every stream ends | Nobody shares a screen or a camera. Who may speak stays the room's own choice, so where only who shares speaks, nobody does |
| `people` | Nothing | No invite is made or used, nobody asks to join or is let in. Its members go in as always, a request that waits keeps waiting, and it can be turned away |
| `closed` | Everyone is out, the queue too, as when disconnected | Nobody goes in, and nobody new joins, as with `people` |

- **The `reason` is for the room's members.** They find the whole restriction in the room (`GET /api/rooms`, `room.updated`) while it lasts. Someone who isn't one gets `kind` and `until`: in a 423, and with an invite or a room's link they open.
- **Over or lifted, nothing starts by itself:** who shared starts again, who was out goes in again.
- Someone let into Xovê who came with an invite to a room that takes nobody isn't in that room yet. The invite stays theirs, to use once it takes people again and until it ends.

## Earlier

`GET /api/earlier` is who was live and who joined lately in my rooms, all together, the newest first:

```json
{ "entries": [ { "room": "7QK2M4XP", "code": "K7Q4M2XP", "name": "Nina", "picture": null,
                 "what": "live", "from": "…", "at": "…" } ],
  "next": "1767301320000000_7QK2M4XP_K7Q4M2XP_live" }
```

- **`what`** is `live` (from `from` until `at`; a screen and a camera together are one) or `joined` (at `at`, with no `from`). `room` and `code` are the room's and the person's codes; the name and picture are the person's now.
- **30 at a time.** `next` goes back as it came, `?before=<next>`, for the following page; null on the last one.
- **Of the last 14 days**, and of each room at most its last 200 times live.
- **Since I came into each room**, and only of who is in it now. Someone already live when I came in has `from` at that moment.
- **Live again within 10 minutes** is the same entry, with another `at`.
- **When it changes**, [`earlier.changed`](events.md#every-event) says so, and `members.changed` when someone joined or went: ask again.

## The stills of live streams

An app's first page shows a small picture of each live stream in my rooms. They're made by whoever shares, and only while someone looks:

1. `GET /api/rooms/{room}/streams/{kind}/still?of=<the sharer's code>` is looking, for 30 seconds more. Ask every 10 to 15 seconds, while that page is open. 200 with the JPEG, 204 when none came yet, 304 when it's the one whose `ETag` came in `If-None-Match`, 404 when it isn't live.
2. The sharer's app hears [`still.wanted`](events.md#every-event), with for how many `seconds` to send; again every 10 seconds at most while someone looks. It sends only a stream it's already sending: nothing starts by this.
3. `PUT /api/rooms/{room}/streams/{kind}/still`, with `Content-Type: image/jpeg` and the JPEG itself as the body: up to 200 KB, 640 pixels on its longer side and 16 on its shorter, 10 a minute for each kind. 409 with `reason: "unwanted"` once nobody looks: stop sending, not sharing.
4. `DELETE /api/stills` when the page closes: whoever sent only for me stops at once (`seconds: 0`).
5. Whoever shares may turn it off, for each stream: `PUT /api/rooms/{room}/streams/{kind}/preview` `{ "on": false }`, or `preview: false` as it starts. The picture is gone at once, `GET` answers 204, nothing is asked for, and a still is refused with `unwanted`. Only the same address turns it on again, or the next stream: a still that was sent before and comes late never does. Each stream in `GET /api/rooms`, `…/outside` and `room.now` says `preview`, so nobody asks while it's off.

Only the newest is kept, in memory, and only with its stream. One over 30 seconds old isn't shown. No answer may be cached (`no-store`), and an app keeps them in memory only.

## The endpoints

A map of the description; the shapes and errors are in [`openapi.json`](openapi.json). The test also checks this table lists the same endpoints.

| Method + path | Who | Does |
| --- | --- | --- |
| `GET /api/health` | Anyone | Liveness (Actuator) |
| `GET /api/oauth2/authorization/google` | Anyone | Starts signing in with Google; `next=signed-in` comes back to `/signed-in` (Google's window, or the tab when the window is blocked), `choose=1` shows Google's account chooser ("Use another account"); `next=app&challenge=…` is the desktop app's, and ends on a page that opens it ([Security](security.md#signing-in-to-the-desktop-app)) |
| `GET /api/login/oauth2/code/google` | Anyone | Google's callback; redirects to `/signed-in` when the sign-in started with `next=signed-in` (`?error=<code>` on a failure), otherwise to `/room` or `/request-access` (`/?error=<code>` on a failure) |
| `POST /api/auth/app/session` | Anyone | The desktop app trades the code from the browser and its secret for its own session: 204 and the cookie. 400 for any code that doesn't work, always with the same words; 429 after 10 failed tries in a minute from the same address ([Security](security.md#signing-in-to-the-desktop-app)) |
| `POST /api/auth/logout` | Signed in | Ends the session; 204 |
| `GET /api/me` | Signed in | Who I am (with my banner, as a profile sends it), and the CSRF cookie; `confirm`: "Is this you?" comes before going in (right after a Google sign-in of an account that already existed, or after 3 days or more away); `setUp`: a member still has "Set up your profile" to do. Each call counts as a visit |
| `POST /api/me/confirm` | Signed in | "Continue as …": go in without "Is this you?", until the next sign-in or long absence. 204 |
| `GET /api/events` | Signed in | My tab's event stream (`text/event-stream`): a snapshot, then every change I may see ([events](events.md)); 429 past 5 open tabs. `?for=app` is the desktop app's, with the rooms people create; `?run=` replaces the stream the same run of the app had open |
| `GET /i/{code}`, `GET /r/{code}` | Anyone | Pages, not calls: an invite's link and a room's own. They open the desktop app at that code, and never say if it exists; 404 only for what isn't written like a code |
| `POST /api/access-requests` | Signed in, not a member | Asks for access, with an optional message and a room's invite (`invite`): let in, they're in that room too. 404 or 410 when the invite can't be used, and 429 after too many that don't exist |
| `GET /api/admin/access-requests` | Admins | The requests waiting |
| `POST /api/admin/access-requests/{code}/approve` | Admins | Makes the person (by their code) a member |
| `POST /api/admin/access-requests/{code}/decline` | Admins | Declines the person's request; they may ask again |
| `GET /api/admin/members` | Admins | The members |
| `DELETE /api/admin/members/{code}` | Admins | Removes a member (by their code) and ends all their sessions |
| `GET /api/admin/rooms` | Admins | Every room, the newest first: `code`, `name`, `picture`, `owner` (`code`, `name`, `picture`), how many `people` and `streams` are in it now, when it was `created`, its `restriction` (`kind`, `until`, `reason`), if any, and `next` (`code`, `name`, `picture`): who would own it without its owner, absent with nobody else in it. Counts only: never who is inside, or what they share |
| `GET /api/admin/rooms/{room}/picture` | Admins | Any room's picture |
| `POST /api/admin/rooms/{room}/transfer` | Admins | Hands it over to who comes `next` (`to`, their code): the moderator who has been in it the longest, or else the member (204). Its owner becomes a member, and their invites are revoked. A restriction stays. 409 when someone else comes next by now, or nobody, and nothing changes |
| `DELETE /api/admin/rooms/{room}` | Admins | Deletes it, as its owner does (204) |
| `PUT /api/admin/rooms/{room}/restriction` | Admins | [Restricts the room](#a-restricted-room) now: `kind`, `until` (or null) and `reason` (204). 422 for a time or a reason that can't be |
| `DELETE /api/admin/rooms/{room}/restriction` | Admins | Lifts it; none there is fine (204) |
| `POST /api/admin/rooms/{room}/streams/stop` | Admins | Ends every stream in it but my own, and answers how many (`count`). They may share again |
| `POST /api/admin/rooms/{room}/disconnect` | Admins | Puts out everyone in it and in its queue but me, and answers how many (`count`). They may come back |
| `GET /api/people` | Members | `?q=`: finds members by a whole code, or by name from 2 characters (any case or accent, names that start with it first), 20 at most; 30 searches a minute, then 429 |
| `GET /api/people/{code}` | Members | A member's profile by their code (any case, hyphen or not), with `joined` (the day the account was made) and, for one of Xovê's admins only, `admin: true`, and for someone who was on Xovê in its first month only, `founder: true`; admins also get the names a person hid |
| `GET /api/people/{code}/rooms` | Members | The rooms I share with them, in the order of mine, each with its `code`, `name`, `picture` and their `role`; with my own code, all of mine. Only rooms I'm in: `[]` when we share none, whether they have others or not |
| `GET /api/people/{code}/statistics` | Members | What they did in the rooms people create, for me and for whoever shares a room with them now: `streamedSeconds`, `watchedSeconds`, `streams`, `messages`, and all 24 `achievements` in order, each with its `what`, `goal`, what they `have` so far and, once earned, `earnedAt`. Whatever is time is in seconds. What was earned stays, even when `have` falls below `goal`. Up to a minute late. 204 without a body when there's nothing to show me, for Xovê's admins too; it doesn't say why |
| `GET /api/people/{code}/comments` | Members | The profile's comments, oldest first, replies under theirs, each saying whether I may delete it; none, with `on: false`, when the owner turned them off |
| `POST /api/people/{code}/comments` | Members | Leaves a comment, 1 to 500 characters, or a reply (`replyTo`, the code of the comment answered; a reply to a reply goes under the first comment); 409 when they're off, 422 for a broken rule |
| `GET /api/people/{code}/{kind}` | Members | A member's `picture` or `banner`; cached for good, since a new image has a new address |
| `GET /api/me/profile` | Members | My profile, with the renames I have left |
| `POST /api/me/set-up` | Members | "Set up your profile"'s Continue: `{ name }` becomes my name for free (no previous name kept, no rename counted), once; 204, 422 for a broken rule, 409 when already set up |
| `PUT /api/me/profile` | Members | Saves my name, About and accounts; 422 for a broken rule, 429 for a 4th rename within 30 minutes |
| `PATCH /api/me/profile` | Members | Saves everything that changed at once, or nothing. A form with `profile` (JSON: `name`, `about`, `accounts`, `picture`, `banner`, `bannerLook`; what's left out stays) and, for a new image, the file in a part called `picture` or `banner`. Each image is `{ crop }` with its file, `{ original, crop }` for one of my originals, or `{ remove: true }`. Refused, it answers as the single calls do, with `field` saying where |
| `POST /api/me/previous-names/hide` | Members | Hides one of my previous names from everyone but admins |
| `POST /api/me/previous-names/hide-all` | Members | Hides all of them |
| `PUT /api/me/{kind}` | Members | Uploads my `picture` or `banner`, PNG or JPEG up to 5 MB, re-encoded without its metadata; an uploaded banner is what shows. With a crop (`x`, `y`, `w`, `h` in the photo's pixels as a browser shows it, upright: a square, or 3 : 1; at least 64 px on its short side), a photo of any size is kept as an **original**, turned upright as its EXIF orientation says, and the image cut from it (512 × 512 or 1500 × 500); a photo over 24 megapixels is kept read smaller, so the list gives each original's size and crop in its own pixels. Without one, the file must already be 512 × 512 or 1500 × 500, and is its own original |
| `GET /api/me/{kind}/recent` | Members, their own | My originals of that kind, newest first, at most six (saving a seventh deletes the oldest): each one's `code`, size, last `crop`, whether today's image is cut from it (`inUse`), and the addresses of the photo and its last cut |
| `GET /api/me/{kind}/originals/{code}` | Members, their own | The photo; anyone else's is 404. Private, cached for good |
| `GET /api/me/{kind}/originals/{code}/cut` | Members, their own | Its last cut, for small copies; the address carries its version. Private, cached for good |
| `PUT /api/me/{kind}/crop` | Members | `{ original, x, y, w, h }` (in the original's pixels, as the list gives its size): today's image cut again from one of my originals (adjusting it, or using a recent one again), with a new address; that original moves first. 400 for a bad crop, 404 for a code that isn't mine |
| `DELETE /api/me/{kind}/originals/{code}` | Members, their own | Forgets an original for good (204); 409 while today's image is cut from it |
| `DELETE /api/me/{kind}` | Members | Removes my picture or banner; a removed banner shows my colours again, if I kept some |
| `PUT /api/me/banner-look` | Members | What my banner shows, `image` or `colours`, and the colours kept for it: a type (`spots` or `bars`) and 1 to 3 colours, each `#rrggbb` with a strength and a place from 0 to 100. `pixels`: whether the desktop app shows it in pixels; left out, it stays, and sent alone, only it changes. 400 for anything else, which changes nothing |
| `PUT /api/me/bans/{room}/shown` | Members | My app showed me that I'm banned from this room: it isn't in the next snapshots. Not being banned, or no such room, is fine (204) |
| `PUT /api/me/comments` | Members | Turns my profile's comments off (hidden, kept) or on |
| `DELETE /api/comments/{code}` | Its author, the profile's owner or an admin | Deletes a comment and its replies; 403 for anyone else |
| `POST /api/room/enter` | Members | Asks for a seat, or my place in the queue; then they come as events |
| `POST /api/room/accept` | Members | Takes the seat offered |
| `POST /api/room/cancel` | Members | Leaves the queue, or turns the offer down |
| `POST /api/streams` | Members with a seat | Starts my screen or camera |
| `POST /api/streams/{kind}/settings` | Its person | Changes my stream's quality and mode |
| `POST /api/streams/{kind}/stop` | Members | Ends my stream of that kind |
| `PUT /api/streams/watching` | Members | What's on my stage |
| `GET /api/rooms` | Members | The rooms I'm in, with my role in each, whether it's a favorite of mine, whether people can ask to join, who may speak in it (`voice`: `everyone`, `streams` or `nobody`), how many people are in it now and who (`here`: `code`, `name`, `picture`), whether someone is live and each stream (`streams`: its person's `code`, `kind` and `preview`), its `description` (or null) and, for its owner and moderators, how many wait to be let in (`asks`). While I'm timed out in one, it also has `timeOut`: `until` and `reason` (or null). For an admin of Xovê it has `admin`: true, and while it's [restricted](#a-restricted-room), `restriction`: `kind`, `until` (or null) and `reason` |
| `GET /api/earlier` | Members | Who was live and who joined lately in my rooms ([Earlier](#earlier)); `before` asks for the next page |
| `POST /api/rooms` | Members | Creates a room (201): `name`, by a person's name's rules, and `asking`. I'm its owner, and everyone may speak in it |
| `PUT /api/rooms/{room}` | Its owner and moderators; another `name`, its owner | Changes the `name`, the `description` (one line, up to 80 characters; an empty one removes it), whether people can ask to join (`asking`), or who may speak (`voice`); what's left out stays. Another `voice` counts at once for everyone inside ([who may speak](architecture.md#who-may-speak)). 400 for a `voice` that isn't one of the three; 403 for a moderator with a `name` that isn't the room's, and nothing is saved |
| `DELETE /api/rooms/{room}` | Its owner | Deletes it, for everyone in it (204) |
| `GET /api/rooms/{room}/picture` | In the room | Its picture |
| `PUT /api/rooms/{room}/picture` | Its owner and moderators | A new picture, cut from the photo at the crop (`x`, `y`, `w`, `h`); the photo isn't kept |
| `DELETE /api/rooms/{room}/picture` | Its owner and moderators | Removes it |
| `PUT /api/rooms/{room}/favorite` | In the room | My own mark on the room (`on`); nobody else sees it |
| `GET /api/rooms/{room}/members` | In the room | Who is in it, with their roles, the longest first |
| `PUT /api/rooms/{room}/members/{person}` | Its owner | Makes them a `MODERATOR` or a `MEMBER` |
| `DELETE /api/rooms/{room}/members/{person}` | Its owner on anyone, a moderator on members | Takes them out |
| `POST /api/rooms/{room}/members/{person}/disconnect` | Its owner on anyone, a moderator on members or an admin of Xovê who is in it on anyone ([above](#muting-stopping-disconnecting-timing-out-and-banning)) | Puts them out of the room now: their seat or place, and their streams (204). They're still a member and may come back |
| `POST /api/rooms/{room}/disconnect` | The same | The same to several (`codes`): answers who is out now (`disconnected`) and whom I can't put out (`refused`) |
| `POST /api/rooms/{room}/streams/stop` | The same | Stops these `streams` (each `code`, and `kind` or both without it): answers those that ended (`stopped`) and whose I can't stop (`refused`) |
| `POST /api/rooms/{room}/members/{person}/microphone/off` | Its owner on anyone, a moderator on members | Turns off their microphone, until they turn it on again (204). 409 when they have no seat in it |
| `POST /api/rooms/{room}/members/{person}/streams/screen/mute` | The same | Turns off the sound of their screen, the same way (204) |
| `PUT /api/rooms/{room}/members/{person}/time-out` | The same | They stay in the room, and can't write, speak or share until `until`; an optional `reason` they see (204). Replaces one already there. 422 for a time or a reason that can't be |
| `DELETE /api/rooms/{room}/members/{person}/time-out` | The same | Ends it now; none there is fine (204) |
| `GET /api/rooms/{room}/bans` | Its owner and moderators | Who is banned (`bans`) and which members are timed out (`timeOuts`), the newest first: each one's `code`, `name`, `picture`, who did it (`by`: `code` and `name`, or null), `at`, `reason` (or null) and, for a time-out, `until` |
| `PUT /api/rooms/{room}/bans/{person}` | Its owner on anyone, a moderator on members | Out of the room and its members, with no way back in until unbanned (204): an optional `reason` they see, and `messages`, to delete what they wrote too |
| `DELETE /api/rooms/{room}/bans/{person}` | Its owner and moderators | Unbans them: they may come in again, and aren't a member by it. Not being banned is fine (204) |
| `POST /api/rooms/{room}/owner` | Its owner | Hands the room over to someone in it (`code`); I become a moderator |
| `POST /api/rooms/{room}/leave` | In the room, but its owner | Leaves for good (204); 409 for the owner, who hands it over or deletes it first |
| `GET /api/rooms/{room}/invites` | Its owner and moderators | Its invites, the newest first: `OPEN`, `WAITING` (sent with someone's request for access), `USED`, `ENDED` or `REVOKED`, who made each and who came in with it. Each has an `id`; its `code` is only for whoever made it. Those that ended or were revoked over 30 days ago go when the next one is made |
| `POST /api/rooms/{room}/invites` | Its owner and moderators | An invite for one person, that lasts an `HOUR`, a `DAY` or a `WEEK` (201) |
| `DELETE /api/rooms/{room}/invites/{invite}` | Its owner and moderators | Revokes it, by its `id` (204); 409 once someone used it |
| `GET /api/rooms/{room}/asks` | Its owner and moderators | Who waits to be let in, the first to ask first |
| `POST /api/rooms/{room}/asks/{person}/let-in` | Its owner and moderators | They're a member; answers who still waits |
| `POST /api/rooms/{room}/asks/{person}/turn-away` | Its owner and moderators | They can ask again after a day; answers who still waits |
| `GET /api/invites/{invite}` | Signed in | What an invite opens: the room's name and picture, who invites and when it ends; `room` only when I'm in it already. 410 when it was used, ended or was revoked, and the detail says which. 403 when I'm banned from it, as at every way into a room. 10 codes that don't exist in a minute, and then 429, here and below |
| `GET /api/invites/{invite}/picture` | Signed in | The room's picture, while the invite can be used; for someone banned from the room, always |
| `POST /api/invites/{invite}/use` | Members | I'm a member of the room; answers it as I see it |
| `GET /api/doors/{room}` | Members | What a room's fixed link (its code) shows: its name and picture, whether I asked (`waiting`), and when I can ask again after a no (`again`). 404 while nobody can ask to join it, as for one that doesn't exist, except for who is in it or already waits |
| `GET /api/doors/{room}/picture` | Members | The room's picture, the same way; for someone banned from the room, always |
| `POST /api/doors/{room}/ask` | Members | Asks to join, with an optional `message` |
| `GET /api/rooms/{room}/outside` | In the room | How it looks without going into it: `total`, `taken`, `waiting`, its `people` and its `streams`, each stream with its `cover` only, and `preview`. Takes no seat, and nobody is told |
| `POST /api/rooms/{room}/enter` | In the room | Goes into it: a seat, or a place in its queue; then they come as events. Leaves any other room, streams included. `utcOffset`, optional: how many minutes ahead of UTC the computer's clock is, from -720 to 840 (400 otherwise); kept in memory only, to know which day or night it is where I am. 412 when it's [older than my last choice](#requests-that-arrive-late) |
| `POST /api/rooms/{room}/accept` | In the room | Takes the seat offered. 412 as above |
| `POST /api/rooms/{room}/exit` | In the room | Goes out of it: my seat, place or offer, and my streams there (204). I'm still a member. 412 when I went in after it |
| `POST /api/rooms/{room}/video` | With a seat in it | A pass to its video, to connect within 2 minutes; with a microphone only if I may speak now, and to send nothing while I'm timed out |
| `POST /api/rooms/{room}/streams` | With a seat in it | Starts my screen or camera there; with `preview: false`, no small pictures of it. Where only who shares may speak, LiveKit lets me by the time this answers, or shortly after when LiveKit is slow. 403 while I'm timed out; 409 when every place is taken (`reason`: `full`) or a moderator stopped this very track (`stopped`) |
| `POST /api/rooms/{room}/streams/{kind}/settings` | Its person | Changes my stream's quality and mode |
| `PUT /api/rooms/{room}/streams/{kind}/cover` | Its person | Gives my stream its cover: 32 × 18 colours in base64 (204). It's what the room looked at from outside shows of the stream |
| `GET /api/rooms/{room}/streams/{kind}/still` | In the room | The newest small picture of `of`'s live stream ([stills](#the-stills-of-live-streams)); asking keeps them coming |
| `PUT /api/rooms/{room}/streams/{kind}/still` | Its person | Gives my live stream its newest small picture, a JPEG, while someone looks (204) |
| `PUT /api/rooms/{room}/streams/{kind}/preview` | Its person | Whether the others may see small pictures of my live stream: `on`, true or false (204). 409 when I don't have that stream |
| `DELETE /api/stills` | Members | I look at none any more (204) |
| `POST /api/rooms/{room}/streams/{kind}/stop` | With a seat in it | Ends my stream of that kind |
| `POST /api/rooms/{room}/messages` | With a seat in it | Writes to everyone in it ([the chat](#the-chat)): `text`, and an optional `mark` and `answers`. 422 for a text that can't be sent or a message that can't be answered, 429 past 5 in 5 seconds, 403 while I'm timed out |
| `PUT /api/rooms/{room}/messages/{message}/reactions` | With a seat in it | Adds or takes away my reaction (204): `emoji` and `on`. 404 for a message no longer known, 422 for anything but one emoji, 429 past 20 in 10 seconds, 403 while I'm timed out |
| `DELETE /api/rooms/{room}/messages/{message}` | With a seat in it: who wrote it, its owner, or a moderator for a member's | Deletes a message (204). 404 for one no longer known |
| `PUT /api/rooms/{room}/typing` | With a seat in it | Says that I'm writing, or stopped (204): `on`. 429 past 10 in 10 seconds, 403 while I'm timed out |
| `PUT /api/rooms/{room}/watching` | With a seat in it | What's on my stage: `sharerCode` and `kind`, or `{}` for nothing. Only to be counted, and told to nobody: `also`, the other streams that play here (each `sharerCode` and `kind`, up to 20), `fullScreen`, and `over`, when the small picture is over another program. What isn't live, and my own, don't count |
| `POST /api/rooms/{room}/talked` | With a seat in it | For how many `seconds` I talked since I last said so: once a minute while I talk, and before going out (204). What counts is never more than the time since then or since I may speak there, and 2 minutes at most |
| `POST /api/livekit/token` | Members with a seat | A token to join the video room |
| `POST /api/livekit/webhook` | LiveKit | The video room's events |

## What the description can't show

- **Signing in.** The first three rows above and logout are Spring Security's and Actuator's, not controllers, so they aren't in the description. "Continue with Google" goes to `/api/oauth2/authorization/google`; Google comes back to `/api/login/oauth2/code/google`, and the API redirects to `/signed-in` when the sign-in started with `next=signed-in` (with `?error=<code>` for a failure), otherwise to `/room` (members) or `/request-access` (everyone else), and a failure to `/?error=<code>` ([Security](security.md#signing-in-with-google)).
- **The webhook's signature.** `POST /api/livekit/webhook` has no session: its `Authorization` header is a JWT that LiveKit signs with the secret it shares with the API, and its `sha256` claim must match the body exactly. Anything else gets 401 and changes nothing ([Security](security.md#livekit-webhooks)).

## Reading the description

- **On GitHub:** [`openapi.json`](openapi.json) itself. Each change to the API shows up as a change to this file in its pull request.
- **Interactive, on your machine:** with the API's settings exported and its database running ([Getting started](getting-started.md#run-the-api)), start it with the description on, then open its page (Swagger UI):

  ```bash
  XOVE_API_DOCS=true ./mvnw spring-boot:run
  # http://localhost:8080/api/docs/ui      the page
  # http://localhost:8080/api/docs         the description, as JSON
  ```

  Its "Try it out" sends your session cookie (sign in through the web app on `localhost` first) and, on changes, copies the `XSRF-TOKEN` cookie into the `X-XSRF-TOKEN` header, as the web app does. It can never do more than you could anyway.
- **From the checks:** each run keeps the description it generated, as the `openapi` artifact.

The servers never set `XOVE_API_DOCS`, so they serve neither the description nor the page: both addresses answer 404 there.
