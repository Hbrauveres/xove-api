# Events

How the API tells the open pages what changed, the moment it changes, with no page asking again. Every page holds one **event stream**; every change in the room, a profile or access is an **event** on it.

## The stream

`GET /api/events`, signed in, answers `text/event-stream` and never ends:

1. **`snapshot`** first: everything this person may see now, the same as the old reads (`me`, `seat`, `room`, `admin`), and the rooms they're in (`rooms`). A page applies it whole.
2. Then **one event per change**, each named (`event: <type>`) with its JSON (`data: …`). An event describes a state, not a step ("this stream has these settings", "this person left"), so applying one twice does no harm.
3. **A comment** (`:`) every 25 seconds while nothing happens, so no proxy takes a quiet stream for a dead one.

A page opens it once and keeps it; when it drops, the browser opens it again and gets a fresh snapshot, so nothing missed matters. At most **5 tabs per person**: a sixth gets `429`.

**Being here is having it open.** A person with a stream open keeps their seat or place in the queue with no other request. When their last stream closes, both are kept **30 seconds**, then given up. A fresh **snapshot** comes again, unasked, when what a person may see changes: when they're let in or removed (`access.updated`), and when they get or lose a seat. When a member is removed, their streams are closed.

## Every event

The audience says who hears it: **members**, **members not admins**, the **seated** (people with a seat), **admins**, or one **person**. Codes are people's codes; `kind` is `screen` or `camera`.

| Event | Audience | Data | Says |
| --- | --- | --- | --- |
| `snapshot` | the stream's person | `me`, `seat`, `room`, `admin`, `rooms` | Everything they may see now; first on every stream |
| `stream.updated` | members | `kind`, `code`, `name`, `picture`, `since`, `settings` | This stream is live, with these settings |
| `stream.ended` | members | `code`, `kind` | This stream ended |
| `seats.updated` | members | `total`, `taken`, `waiting` | How full the room is |
| `watch.updated` | seated | `code`, `sharerCode`, `kind` | This person watches that stream |
| `watch.cleared` | seated | `code` | This person watches nothing |
| `person.arrived` | seated | `code`, `name`, `picture`, `since` | This person is in the room, since then |
| `person.left` | seated | `code` | This person left the room |
| `person.changed` | members | `code`, `name`, `picture` | This person's name or picture changed |
| `profile.changed` | members not admins; admins | `profile` | This member's profile, as each reads it (admins also see hidden names) |
| `comments.changed` | members | `code` | The comments on this person's profile changed (added, deleted, turned off or on): read them again |
| `comment.added` | person (the profile's owner) | `code`, `by`, `name`, `picture`, `at`, `reply` | Someone (`by`) left a comment, or a reply, on my profile: for my bell. Not sent for my own |
| `seat.updated` | person | `status`, `place`, `until`, `seconds` | Where I stand: `in`, `waiting` (with `place`), `offered` (until then) or `out` |
| `access.updated` | person | `status` | My access: `PENDING`, `MEMBER`, `DECLINED` or `NONE` |
| `access.requested` | admins | `request` | Someone asks for access |
| `access.decided` | admins | `code` | Their request was approved or declined |
| `member.added` | admins | `member` | Someone became a member |
| `room.updated` | each person in the room | `room` | A room I'm in, as `GET /api/rooms` answers: I made it, came into it, or its name, picture, asking or my role changed. Also my own favorite, told only to me |
| `room.gone` | the person | `code` | I'm no longer in this room: I left, was taken out, or it was deleted |
| `members.changed` | each person in the room | `code` | Who is in it, or a role, changed: read its members again. Always after `room.updated` |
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
- **Deadlines run out on time.** A kept seat, an offer or a seat never used ends at its time: `RoomEvents` schedules the next one and publishes what changed then. Nothing runs on an interval.
- **Kafka**, one per environment, carries them: topic `xove.events`, 1 partition (one order), kept 1 hour, created by the API at start. Each running copy of the API reads it with a group of its own, from the newest event, and **forwards only its own copy's events**: the room lives in each copy's memory, and during a deploy two copies run for a moment.
- **A lost event** (Kafka didn't take it) sends every open stream a fresh snapshot. With Kafka out of reach, a send gives up after 2 seconds (`max.block.ms`), so the action that made the change still answers.
- **At a stop**, the API closes every stream; the pages open them again on the copy that serves.

## Adding an event

1. A record in `XoveEvent`, with `@Name("thing.happened")` and its `audience()`. Its fields are its JSON: codes, never ids.
2. Publish it where the change happens: `EventPublisher.publish(…)` (after the commit), or, for the room, nothing: `RoomState` describes it and `RoomEvents.changed()` sends it.
3. A row in the table above; `EventsDocTest` fails until it's there.
4. The web app's side: its type, and what it does with it.
5. A test that the change sends it (see `RoomEventsFlowTest`).
