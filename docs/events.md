# Events

How the API tells the open pages what changed, the moment it changes, with no page asking again. Every page holds one **event stream**; every change in the room, a profile or access is an **event** on it.

## The stream

`GET /api/events`, signed in, answers `text/event-stream` and never ends:

1. **`snapshot`** first: everything this person may see now, the same as the old reads (`me`, `seat`, `room`, `admin`). A page applies it whole.
2. Then **one event per change**, each named (`event: <type>`) with its JSON (`data: …`). An event describes a state, not a step ("this stream has these settings", "this person left"), so applying one twice does no harm.
3. **A comment** (`:`) every 25 seconds while nothing happens, so no proxy takes a quiet stream for a dead one.

A page opens it once and keeps it; when it drops, the browser opens it again and gets a fresh snapshot, so nothing missed matters. At most **5 tabs per person**: a sixth gets `429`.

**One stream per run of an app.** A computer that slept or changed networks leaves its stream dead, and the API can take minutes to notice; an app that reconnects meanwhile would count its own dead ones. So a stream can say whose it is: `?run=<word>`, a random word the app made when it opened (8 to 43 letters, digits, `-` or `_`; the same one as in [`X-Xove-Move`](api.md#requests-that-arrive-late) will do; anything else gets `400`). It **replaces** the one the same person has open with the same word: the old one ends and is never counted beside it, and the person never stops being here. The same word on another person's stream, or on the web's and the app's, has nothing to do with it. An app keeps the word until it closes, and has one stream at a time with it. Without `run`, nothing is replaced.

**Being here is having it open.** A person with a stream open keeps their seat or place in the queue with no other request. When their last stream closes, both are kept **30 seconds**, then given up. A fresh **snapshot** comes again, unasked, when what a person may see changes: when they're let in or removed (`access.updated`), and when they get or lose a seat. When a member is removed, their streams are closed.

## The desktop app's stream

`GET /api/events?for=app`. The web's stream knows today's one room and nothing of the rooms people create; the app's is the other way round. Names, profiles, comments and access are the same on both.

- **Its snapshot** has `rooms` (as `GET /api/rooms` answers) and `inside`: the room I went into, as `{ room, seat, view }`, or null. `seat` is what `seat.updated` says; `view` is what goes on in it, as a stream action answers, and null until I have a seat. Three more fields say how new it is ([why](api.md#requests-that-arrive-late)): `moved`, when I last went into or out of a room by my choice (0: not since the API started); `by`, the app that asked for it, null when it didn't say; `started`, when the API started.
- **Inside a room, the events are today's room's**, with one more field, `room`: `stream.updated`, `stream.ended`, `seats.updated`, `watch.updated`, `watch.cleared`, `person.arrived` and `person.left`, only to those with a seat in it; `seat.updated`, only to its person, with `moved` and `by` as in the snapshot once I moved: with a smaller `moved` than the app already knows, it's old news. Going into the room I'm already in says it again, with the new `moved`. A seat given or lost comes as a fresh snapshot.
- **From outside, a member hears `room.now`**: who is in (`here`: each one's `code`, `name` and `picture`, the first to arrive first), how many they are (`people`), whether someone is live, and each stream (`streams`: its person's `code`, its `kind`, and whether they let others see [small pictures of it](api.md#the-stills-of-live-streams), `preview`, the oldest first). It says all of it every time, as each room in `rooms` does. Its `version` grows whenever `GET /api/rooms/{room}/outside` would answer something else (who is in it, a stream, its cover, its `preview`, the queue): an app that shows the room from outside asks again then. After a new snapshot it asks again too, as the versions start over with the API. Nobody else hears anything of the room.
- **`room.gone` is also being out of it**, whatever I had there.
- **A ban is told once**: `bans` in the snapshot has each one that no app has shown me yet, the oldest first, as `{ code, room: { name, picture }, reason }`. An app that showed one, from there or from `room.gone`, says so (`PUT /api/me/bans/{room}/shown`), and it isn't in the next snapshot.
- **The chat is heard from the moment I have a seat, and never again:** `message.sent` goes to the open apps of those with a seat in the room right then, the sender's too. It isn't in any snapshot, so what was said before I came in, or while my stream was down, is gone. `message.reacted` and `message.deleted` go the same way: an app ignores them for a message it doesn't have. So does `person.typing`, to everyone but who writes: it has no end of its own, so an app takes the person away when their message comes, when they leave, or a few seconds after the last one. An app that sent a `mark` with its message ([API](api.md#the-chat)) gets it back in the event, and so knows its own; nobody else gets the mark.
- **Put out by someone:** `seat.updated` with `out` and `disconnected: true` comes first, then the snapshot. An app that goes back in by itself after losing its seat shouldn't after this one.
- **Stopped by someone:** my own `stream.ended` comes with `byModerator: true` first, or `byAdmin: true` in its place, and then as everyone gets it. Nobody else is told that a moderator did it, and nobody is told who.
- **Being here counts apart:** an open app keeps a seat in the rooms, an open page one in today's room. Together they're the 5 a person may have.

## Every event

The audience says who hears it: **members**, **members not admins**, the **seated** (people with a seat), **admins**, or one **person**. Inside a room people created, the same events go to those in it ([above](#the-desktop-apps-stream)). **(web)** and **(app)** say which stream; without them, both. Codes are people's codes, or a room's; `kind` is `screen` or `camera`.

| Event | Audience | Data | Says |
| --- | --- | --- | --- |
| `snapshot` | the stream's person | the web's: `me`, `seat`, `room`, `admin`; the app's: `me`, `admin`, `rooms`, `bans`, `inside`, `moved`, `by`, `started` | Everything they may see now; first on every stream |
| `stream.updated` | members (web) | `kind`, `code`, `name`, `picture`, `since`, `settings` | This stream is live, with these settings |
| `stream.ended` | members (web) | `code`, `kind`; on the app's, to its person, `byModerator` when a moderator stopped it, or `byAdmin` when an admin of Xovê did | This stream ended |
| `seats.updated` | members (web) | `total`, `taken`, `waiting` | How full the room is |
| `watch.updated` | seated | `code`, `sharerCode`, `kind` | This person watches that stream |
| `watch.cleared` | seated | `code` | This person watches nothing |
| `person.arrived` | seated | `code`, `name`, `picture`, `since` | This person is in the room, since then |
| `person.left` | seated | `code` | This person left the room |
| `person.changed` | members | `code`, `name`, `picture` | This person's name or picture changed |
| `profile.changed` | members not admins; admins | `profile` | This member's profile, as each reads it (admins also see hidden names) |
| `comments.changed` | members | `code` | The comments on this person's profile changed (added, deleted, turned off or on): read them again |
| `comment.added` | person (the profile's owner) | `code`, `by`, `name`, `picture`, `at`, `reply` | Someone (`by`) left a comment, or a reply, on my profile: for my bell. Not sent for my own |
| `seat.updated` | person (web) | `status`, `place`, `until`, `seconds`; on the app's, `disconnected` when someone put me out, and `byAdmin` beside it when that was an admin of Xovê | Where I stand: `in`, `waiting` (with `place`), `offered` (until then) or `out` |
| `access.updated` | person | `status` | My access: `PENDING`, `MEMBER`, `DECLINED` or `NONE` |
| `access.requested` | admins | `request` | Someone asks for access |
| `access.decided` | admins | `code` | Their request was approved or declined |
| `member.added` | admins | `member` | Someone became a member |
| `room.updated` | each person in the room (app) | `room`; `byAdmin` when an admin of Xovê handed it over | A room I'm in, as `GET /api/rooms` answers: I made it, came into it, or its name, description, picture, asking, voice, my role or how many wait to be let in changed, or the whole room was restricted or no longer is (`restriction`, while it lasts). Also my own favorite and my time-out (`timeOut`, while it lasts), told only to me |
| `room.gone` | the person (app) | `code`; when I was banned also `banned` (`reason`, or null in it); `byAdmin` when an admin of Xovê deleted it | I'm no longer in this room: I left, was taken out or banned, or it was deleted |
| `time-out.updated` | the person (app) | `room`, `until`, `reason` | I can't write, speak or share in this room until then, and why (or null). Both are null once it's over, ended early or by itself |
| `microphone.off` | the person (app) | `room` | A moderator turned off my microphone in this room. I may turn it on again |
| `stream.muted` | the person (app) | `room`, `kind` (always `screen`) | A moderator turned off the sound of my stream in this room. I may turn it on again |
| `bans.updated` | the room's owner and each moderator (app) | `room` | Someone was banned, unbanned or timed out in this room, or a time-out ended, also by itself: read `GET /api/rooms/{room}/bans` again |
| `message.sent` | each person with a seat in the room right then (app) | `room`, `message`, `code`, `name`, `picture`, `text`, `at`; to the sender also `mark`, when their app sent one; for an answer, `answers` (`message`, `code`, `name`, `text`) | Someone (`code`) wrote this to everyone in the room. `message` is the message's own code; `answers` is the message it answers, with its first 200 characters in one line |
| `message.reacted` | as `message.sent` (app) | `room`, `message`, `reactions` (each `emoji` with its `people`: `code`, `name`) | All the reactions this message has now, in the order each kind first came, and each one's people in the order they came. Empty when the last one went |
| `message.deleted` | as `message.sent` (app) | `room`, `message` | This message was deleted: its words go, also where an answer repeats them |
| `person.typing` | each other person with a seat in the room right then (app) | `room`, `code`, `name`, `on` | This person is writing in the room's chat, or stopped. Said again while they write; a message of theirs comes without it |
| `still.wanted` | who shares it (app) | `room`, `kind`, `seconds` | Someone looks at this live stream of mine from outside: send [a still](api.md#the-stills-of-live-streams) now and then one every 10 to 15 seconds, for so many seconds from now. 0: stop. An app that isn't sending that stream ignores it. It doesn't say who looks |
| `room.asked` | the room's owner and each moderator (app) | `code`, `name`, `asker` (`code`, `name`, `picture`) | Someone asks to join a room I look after |
| `room.answered` | who asked (app) | `code`, `name`, `in` | The answer: whether I'm in that room now. Also a no when the room is deleted |
| `room.now` | the room's members (app) | `code`, `people`, `live`, `version`, `here`, `streams` | How many people are in this room of mine and who, whether someone is live and with what, and that how it looks from outside changed |
| `earlier.changed` | the room's members (app) | `code` | Someone stopped being live in this room: what `GET /api/earlier` answers is another. It doesn't say what, since each member sees it only from when they came in |
| `members.changed` | each person in the room (app) | `code` | Who is in it, or a role, changed: read its members again. Always after `room.updated` |
| `member.removed` | admins | `code` | A member was removed |

`EventsDocTest` checks this table names every event the code has, and only those.

## Inside the API

```
a change (a request, LiveKit, a deadline, a stream closing)
  → the room, a profile or access changes, in memory or in the database
  → EventPublisher: the event, as JSON, to Kafka's topic xove.events (after the database commits)
  → EventListener: read back from Kafka
  → EventHub: to every open stream whose person is in its audience
```

- **Events are classes.** Each is a record in `XoveEvent`, named with `@Name` and with its `audience()`.
- **The room's events come from a comparison.** Whatever changes the room calls `RoomEvents.changed()`: it reads the room again, compares it with what it last published (`RoomState`), and publishes only the differences. A change nobody told it about still goes out at the next one.
- **A room people created is told by its change, not its contents.** `RoomChanged` says which room and whom to tell, once per change however many people are in it. When it comes back from Kafka, `EventHub` reads the room for each of them (`Snapshots.room`) and sends `room.updated`, or `room.gone`. So two changes at the same moment can arrive in any order, and each app still ends with the room as it is. It never leaves the API itself (`@Internal`).
- **A microphone or a sound turned off by a moderator is told once LiveKit did it**, and only when it was on.
- **A time-out is told the same way**, by `TimeOutChanged`, and why someone was banned is read only as `room.gone` is made. So a reason never goes through Kafka, which would keep it for that hour.
- **Each room people create has its own** `RoomEvents` (`OneRoomEvents`): the same comparison, sent as `InRoom`, which adds the room and names who may hear it.
- **Deadlines run out on time.** A kept seat, an offer or a seat never used ends at its time: `RoomEvents` schedules the next one and publishes what changed then. Nothing runs on an interval.
- **Kafka**, one per environment, carries them: topic `xove.events`, 1 partition (one order), kept 1 hour, created by the API at start. Each running copy of the API reads it with a group of its own, from the newest event, and **forwards only its own copy's events**: the room lives in each copy's memory, and during a deploy two copies run for a moment.
- **A chat message never goes through Kafka**, nor do its reactions, its deletion or who is writing: Kafka would keep them for that hour. `EventPublisher.passOn` hands each straight to this copy's `EventHub`, once for each person with a seat then. `Chat` does it on one thread of its own, in the order the changes were made, which is one at a time in each room: everyone gets a message first, then its reactions, and nothing of it after its deletion.
- **A still never is in an event**, nor in Kafka: only `still.wanted` is, which says how long to send for. It's told again while someone looks, so one that's lost makes a sharer stop early, never go on.
- **A lost event** (Kafka didn't take it) sends every open stream a fresh snapshot. With Kafka out of reach, a send gives up after 2 seconds (`max.block.ms`), so the action that made the change still answers.
- **At a stop**, the API closes every stream; the pages open them again on the copy that serves.

## Adding an event

1. A record in `XoveEvent`, with `@Name("thing.happened")` and its `audience()`. Its fields are its JSON: codes, never ids.
2. Publish it where the change happens: `EventPublisher.publish(…)` (after the commit), or, for the room, nothing: `RoomState` describes it and `RoomEvents.changed()` sends it.
3. A row in the table above; `EventsDocTest` fails until it's there.
4. The web app's side: its type, and what it does with it.
5. A test that the change sends it (see `RoomEventsFlowTest`).
