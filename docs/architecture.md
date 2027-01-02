# Architecture

How the API is built: its place in Xovê, its modules, the path of a request, the room's seats and streams, its events, LiveKit, and what lives in memory or in the database. The endpoints are in [API](api.md), the tables in [Data model](data-model.md), the protections in [Security](security.md).

## Components

```mermaid
flowchart LR
  B[Browser<br/>React app] -->|HTTPS| P[Reverse proxy<br/>TLS + routing]
  P -->|/api/*| A[API<br/>this repo]
  P -->|everything else| W[Web app<br/>xove-web]
  A -->|private network| D[(PostgreSQL)]
  A <-->|private network| K[(Kafka)]
  A -.->|each page's event stream| B
  B -->|signaling, through the proxy| L[LiveKit]
  B -.->|video, straight to LiveKit| L
  L -->|signed webhooks| A
```

| Component | What it does | Tech |
| --- | --- | --- |
| **API** (this repo) | Sign-in, sessions, access requests, admin actions, the room's seats and live streams, LiveKit tokens and webhooks | Java 21, Spring Boot 4 (Web MVC, Security, Data JPA, Actuator), Maven |
| **Web app** ([`xove-web`](https://github.com/Hbrauveres/xove-web)) | The single-page app the browser runs | React, TypeScript |
| **Kafka** | Carries the API's events, from the part that changed something to the event streams of the open pages ([Events](events.md)) | [Apache Kafka](https://kafka.apache.org), one single-node broker per environment, no volume |
| **PostgreSQL** | Users, their profiles and images, access requests, sessions | PostgreSQL 17; the schema is the API's ([Data model](data-model.md)), applied by Flyway when it starts |
| **LiveKit** | Receives each screen and camera once and forwards it to every viewer | A self-hosted [LiveKit](https://livekit.io) server (a WebRTC SFU), one per environment |
| **Reverse proxy** | HTTPS certificates; sends `/api/*`, and the links to an invite (`/i/*`) and a room (`/r/*`), to the API and everything else to the web app | Caddy |

The database and Kafka are reachable only by the API, each on its own private network; only the proxy and LiveKit's media ports face the internet.

**Released on its own.** The API and the web app each have their own repo, image, version and rollback: deploying one never restarts the other. So they can run at different versions, and the API changes first: it stays compatible with the web app that's live, and a web release that needs something new is made only once that API is live. On a server, a new version starts next to the one serving, and takes over only once it's healthy, so a deploy fails no request.

**Signaling vs media.** Joining the video room, knowing who's there and which tracks exist happens over a WebSocket through the proxy. The video itself goes straight to LiveKit (UDP, with a TCP fallback). The API never touches media: it decides who may join, and LiveKit tells it what happened.

## Modules

One package per part of the domain, under `dev.hbrauveres.xove`. Each holds its controller, its logic and its data, so a change usually stays inside one package.

| Package | Owns | Main classes |
| --- | --- | --- |
| *(root)* | Starting the app (`XoveApiApplication`) | `XoveApiApplication` |
| `auth` | What happens after Google confirms who you are (where it comes back to, Google's account chooser, "Is this you?"), `/api/me`, turning the signed-in account into a `User` | `LoginSuccessHandler`, `SignInReturn`, `AccountChooserResolver`, `ConfirmMark`, `AdminAuthoritiesMapper`, `CurrentUser`, `MeController` |
| `auth.app` | Signing in to the desktop app through the browser: the sign-in under way, the page that opens the app, the one-time code and its trade for the app's own session, and an open app counting as being there ([Security](security.md#signing-in-to-the-desktop-app)) | `AppSignInStart`, `PendingSignIns`, `AppSignInHandler`, `AppSignIns`, `AppSignInPage`, `AppSignInController`, `AppVisits` |
| `user` | Users, their status (`NONE`, `PENDING`, `MEMBER`, `DECLINED`) and their code; the name rules; who's in the room by name and picture | `User`, `UserService`, `Codes`, `NameRules`, `PeopleDirectory` |
| `profile` | Profiles: reading a member's, changing your own (name with its limit, previous names, About, accounts, images cut from their kept originals, the recent originals, the banner's colours and whether it shows them or the picture; one at a time, or all at once), and the search | `ProfileService`, `ProfileController`, `ImageCheck`, `ImageCrop`, `BannerCheck`, `SearchLimit` |
| `comment` | Comments on profiles: reading, leaving, replying, deleting, the owner's switch | `CommentService`, `CommentController`, `ProfileComment` |
| `access` | Every rule about who gets in: requesting, approving, declining, removing | `AccessService`, `AccessRequestController`, `AccessRequest` |
| `admin` | The admin endpoints, on top of `access` | `AdminController` |
| `room` | The seats and the queue | `RoomSeats` (plain Java), `RoomController` |
| `stream` | The live streams, their settings, and who watches what | `Streams`, `Watching` (plain Java), `StreamsController` |
| `rooms` | The rooms people create: their name, description, picture, members and roles, invites and who asks to join, and what happened lately in them, kept in the database; and the pages of their links, which open the desktop app. What goes on in one is `inside`; today's one room, the web's, is `room` | `RoomService`, `RoomsController`, `RoomAction` (who may do what, and on whom), `Moderation` (muting, stopping streams, disconnecting, timing out, banning), `Sanctions` (who is timed out or banned now), `AdminRooms` and `Restrictions` (what a whole room is restricted from), `TimeOutEnds` (when a time-out runs out), `Voice` (who may speak), `RoomInvites`, `RoomAsks`, `Earlier` (who was live and who joined), `CodeTries`, `LinkController`, `Room`, `RoomMember` |
| `inside` | Being in one of the rooms people create: each room's own seats, streams and events, one room at a time, and the pass to its video | `LiveRooms` (all of them, in memory; who may speak), `InsideService` (who may), `InsideController` |
| `livekit` | Tokens to join the video room, and LiveKit's webhooks | `LiveKitTokens`, `LiveKitController`, `VideoRooms` (each room's video: its pass, what someone may send, taking someone out), `MaySend`, `LiveKitWebhookVerifier`, `LiveKitWebhookController` |
| `events` | The events: each page's event stream, its snapshot, publishing to and reading from Kafka, the room's comparison and deadlines ([Events](events.md)) | `XoveEvent`, `EventPublisher`, `EventListener`, `EventHub`, `EventsController`, `RoomEvents` |
| `counting` | What each person did in the rooms people create, as totals only: hours streamed and watched, streams, messages, and what they earned | `Counting` (plain Java: what's counted, and for whom), `Counts` (writes it down), `Earned` (what's earned by rooms, invites and comments), `Statistics` (gives it out, to whom may see it), `Count`, `Achievement` |
| `config` | Security, the app's settings, and the page that opens the desktop app | `SecurityConfig`, `XoveProperties`, `AppPage` |
| `inside`, its stills | The small pictures of live streams: who looks, asking the sharer's app for them, and the newest of each | `Stills`, `StillsController`, `Still` and `StillPicture` (drawing it again) |
| `inside`, its chat | What people in a room write to each other, passed on to who has a seat there and never saved; answers, reactions and deleting | `Chat`, `ChatController`, `SentLately` (how fast, and what came twice), `Remembered` (the last messages, a while), `Emoji` (what is exactly one) |

**The rules are plain Java.** `RoomSeats`, `Streams` and `Watching` know nothing about Spring, HTTP or the database: the controllers translate requests into calls on them, and their `*Config` class creates one of each, `RoomSeats` and `Streams` with the app's clock (`ClockConfig`, UTC). Tests create them with a clock of their own and move time instead of waiting ([Testing](testing.md)).

## A request's path

`POST /api/streams`, a member starting to share their screen:

```mermaid
sequenceDiagram
  participant B as Browser
  participant F as Spring Security filters
  participant C as StreamsController
  participant U as CurrentUser
  participant R as RoomSeats
  participant S as Streams
  participant D as PostgreSQL
  B->>F: POST /api/streams (session cookie, CSRF header)
  F->>D: load the session
  F->>F: CSRF token matches? signed in?
  F->>C: the request, with the Google account
  C->>U: member(account)
  U->>D: find the user
  U-->>C: the User (or 403)
  C->>C: a valid body? (or 400)
  C->>R: seated?
  R-->>C: yes (or 409)
  C->>S: start(screen, connection, track, settings)
  S-->>C: the stream (or 409 when every stream place is taken)
  C-->>B: 200 and the streams
```

1. **The filters** load the session from PostgreSQL and renew its cookie for 30 days, then refuse a state-changing request without the CSRF token (403), and then anyone not signed in (401). The CSRF check comes first, so a signed-out request without the token gets 403 (`ErrorStatusTest`). `/api/admin/**` also needs the admin role. Details in [Security](security.md).
2. **The controller** turns the signed-in Google account into the user (`CurrentUser.member`: 403 for someone who isn't a member), checks the body (400 for an unknown kind or settings that don't fit it), and checks the rule that spans modules (here: only someone with a seat may share, 409).
3. **The logic** (`Streams`) applies the domain's rules and answers, or throws an exception the controller turns into a status.
4. **The room's events:** the controller calls `RoomEvents.changed()`, which publishes `stream.updated` through Kafka to every member's open event stream ([Events](events.md)).
4. **Errors** come back as [RFC 9457](https://www.rfc-editor.org/rfc/rfc9457) problem details; their `detail` is the message the web app shows.

Only the session, the user and access requests touch the database during a request; the room's state never does.

## The room: seats, the queue and streams

The API owns **who** is in the room and **which streams** are live (spec 0060). LiveKit carries the video.

```mermaid
sequenceDiagram
  participant S as Sharer's browser
  participant A as API
  participant L as LiveKit
  participant V as Viewer's browser
  S->>A: POST /api/room/enter
  A-->>S: in (a seat)
  S->>A: POST /api/livekit/token
  A-->>S: signed token (room, identity, allowed sources)
  S->>L: connect with the token
  Note over S: clicks "Share my screen", picks a window
  S->>L: publish screen track
  S->>A: POST /api/streams (screen, its connection and track ids)
  A-->>V: event stream.updated (on the stream V keeps open)
  L-->>V: screen track
  Note over S: stops sharing
  S->>A: POST /api/streams/screen/stop
  A-->>V: event stream.ended
```

### Seats and the queue

- **6 stream places** (screens and cameras live at once). The number is a setting both apps share, `XOVE_STREAM_PLACES` (1 to 6, 6 when not set); the API refuses a stream past it with 409 `full`, and says it in the streams answer's `places`.
- **Offered qualities** (`XOVE_SCREEN_QUALITIES`, `XOVE_CAMERA_QUALITIES`, shared with the web app): a stream asking for a known quality that isn't offered is stored as the nearest offered one.
- **From outside** a room that people create, its members see who is in it, who is live and how many wait (`InsideController`, `/outside`), without a seat or a pass to its video. Of each stream that view has only its cover (`Cover`): 32 × 18 colours that the PC of whoever shares sends, kept in memory with the stream and gone with it. A cover of any other size is refused. Who is in and what each one shares also come with each room in the list of rooms and with `room.now`, from memory (`WhoIsIn`), so a page with every room asks for none of them. `room.now` carries a `version` that grows with each change, so a page knows when to ask again.
- **20 seats,** sharers included. The number is a setting, `XOVE_ROOM_SEATS` (1 to 20, 20 when not set); a test environment can use fewer to try the queue.
- **Only someone with a seat gets a LiveKit token,** so the room can't go past the seats.
- **Entering:** the room page asks for a seat (`POST /api/room/enter`). With one free and nobody waiting, you're in. Otherwise the waiting screen shows your place, which moves as events (`seat.updated`); it asks once.
- **A free seat is offered** to the first in the queue: a popup with "Enter room" and "Cancel", and 60 seconds to answer (the tab's title says "Your turn"). The seat is held for them meanwhile. "Cancel" leaves the queue; no answer moves them to the end, and the next person gets the popup.
- **Being here is having the event stream open** ([Events](events.md)). While a person's page holds it, their seat or place is theirs with no other request, and the video dropping changes nothing (the page reconnects it). When their last stream closes (the tab closed, the connection dropped), both are **kept 30 seconds**, then given up.
- **A seat never used** (a token handed out, nobody joined LiveKit) is given up after 60 seconds.
- **Deadlines run out on time,** with no request: the API schedules the next one (a kept seat, an offer, a seat never used), and tells the room what changed then ([Events](events.md#inside-the-api)).

### Streams

1. **Up to 6 live streams,** each a person's screen or camera. Someone with both uses 2. A voice (the microphone) is never a stream: it comes with a screen or a camera, takes no place, and its track ending ends nothing. Nobody is pushed out: with 6 live, the start buttons wait.
2. **Stop:** the lit button, the menu's Stop, or the browser's own bar stops the video and ends the stream. Only its person can stop or change a stream.
3. **Reload while sharing:** the page sees the API lists a stream of its own that nothing sends, and ends it.
4. **Everyone** hears the streams start, change and end as events, and plays them from LiveKit. People sharing see their own streams, as viewers do, without their sound.
5. **A sharer leaves** (closes the tab, loses connection, crashes): LiveKit sends the API a signed webhook, and the API ends all of that person's streams at once, so nobody watches a frozen picture; their seat is kept as above. A stopped track ends just that stream. Only one connection per person: opening the room on a second device disconnects the first. Specs: `0038`, `0060`.
6. **Settings:** each stream is sent with a quality and a mode (Smooth or Sharp). The sharer's browser changes them live and tells the API (`POST /api/streams/{kind}/settings`); every viewer hears them as an event.

**Who watches what:** each browser reports what's on its stage (`PUT /api/streams/watching`), once it has been still for a second, and again when an event shows the API lost it. The seated hear everyone's as events, for the people panel.

**A still** is a small picture of a live stream, for the room's members who look from outside (`Stills`). Asking for one is looking for 30 seconds more, and the sharer's app is told to send for as long (`still.wanted`), so it all stops by itself when nobody asks. Whoever shares may turn it off for a stream, which is kept with it (`Stream.preview`) and told as part of how the room looks from outside. The newest stays in memory with its stream, and is gone with it ([Security](security.md#stills-of-someones-screen)).

**The chat** of a room people create saves nothing: a message goes to the open apps of whoever has a seat at that moment. It's in no table, no log, and not in Kafka ([Events](events.md#inside-the-api)). Each message has a code of its own, drawn when it's sent.

So that a message can be answered, reacted to and deleted, the API remembers a little of each room's last 500 (`Remembered`): the code, who wrote it, its first 200 characters and its reactions. In memory only, for at most 12 hours, and never after the last seat in the room is given up. A deleted message's words and reactions go at once; only whose it was stays, so that deleting it twice is fine. Each change is made with the room's seats held (`RoomSeats.whileSeated`) and put in line to be told in the same step, so nobody without a seat changes anything and a room that emptied never starts remembering again by a late request.

**Who was live** in a room people create is written down once they stop (`OneRoomEvents` tells `Earlier`), on a thread of its own, so no stream waits for the database. What's on when the API stops isn't: an app that registers its streams again counts from then.

Where this state lives, and what a restart does to it: [Memory and the database](#memory-and-the-database).

## LiveKit

**Tokens.** A member with a seat asks for a token (`POST /api/livekit/token`); the API signs it with the key pair it shares with LiveKit, and the browser connects to LiveKit with it. What a token allows is in [Security](security.md#livekit-tokens).

**Identities are codes.** A person's LiveKit identity is their code, so the webhook knows who an event is about from the identity alone, with no lookup; anything that isn't a well-formed code is ignored.

**Webhooks.** LiveKit posts every room event to the API, signed with the same key pair. The API refuses anything whose signature doesn't check out, ignores events from any room but its own (`LIVEKIT_ROOM`), and acts on three:

| Event | What the API does |
| --- | --- |
| `participant_joined` | The seat is used (`RoomSeats.joined`) |
| `participant_left` | That connection's streams end (`Streams.connectionLeft`); what they watched is forgotten. The seat isn't touched: it follows its person's event stream |
| `track_unpublished` | That screen or camera ends (`Streams.trackUnpublished`) |

After each one, the room's changes go out as events. Each environment has its own LiveKit server, key pair and room, so nothing signed for one is accepted by another. The API only needs `LIVEKIT_URL`, the key pair and `LIVEKIT_ROOM` ([Getting started](getting-started.md#environment-variables)).

**The rooms people create** each have a LiveKit room of their own, named after the environment's and the room's code (`VideoRooms`). The same events of theirs change only that room. The API also calls LiveKit, at `LIVEKIT_API_URL`: someone who loses their seat, leaves or is taken out of the room is taken out of its video, and so is anyone who comes in without a seat; a deleted room's video is closed. The calls run on their own thread, three tries each, so nothing waits for LiveKit, but the start of a stream in one case (below).

### Who may speak

A room's owner and moderators choose its `voice`: `everyone` with a seat, `streams` (only someone whose screen or camera is live) or `nobody`. LiveKit enforces it: a pass allows a microphone only to someone who may speak then, and LiveKit's `UpdateParticipant` changes that for someone connected. It refuses a microphone that isn't allowed, and cuts one that no longer is. Screens, their sound and cameras are allowed to everyone but who is timed out, who may send nothing (`MaySend`). The web app's one room has no such choice, and its token always allows a microphone.

| When | LiveKit is told about |
| --- | --- |
| The room's choice is saved | Everyone with a seat |
| Someone joins the video (`participant_joined`) | Them. LiveKit starts from the pass they came in with, and an older one can say more than they may do now |
| Someone's last stream ends, however it ended | Them |
| Someone starts a stream, with `streams` | Them, before the request is answered: their app may open the microphone right after. A slow LiveKit is waited for 2 seconds at most |
| Someone is timed out, or no longer is | Them. Timed out, they may send nothing at all |
| Someone enters saying they're already in the video (after an API restart) | Them, 5 seconds later, once their app has said again what it shares |

**No order to get wrong.** The message says nothing of what changed: `LiveRooms.maySend` reads the time-out and the choice from the database, and the live streams from memory, right before each call, and the calls go one at a time. Each change asks for a call after it's made, so the last call always says how things are. Changes that come while one waits share it. No transaction or lock is held meanwhile. After three failed tries the API logs it, and the next join or change makes it right.

### Muting, stopping, disconnecting, time-outs and bans

`Moderation` does all of them. A time-out and a ban are kept, and hold the room as every change to who is in it does, so two people acting on someone at once, or someone coming in at that moment, take turns. The others change only what goes on now: they ask the database who may, hold nothing, and then act.

- **Muting** asks LiveKit which tracks the person has (`GetParticipant`) and turns off the one that's on (`MutePublishedTrack`, only ever with `muted: true`). Their right to send stays, so they may turn it on again.
- **Stopping a stream** takes it off the list, and then tells LiveKit twice: that its person may no longer send that screen or camera, which cuts it, and right after what they may send as always. So nothing but that stream is touched, and they may share again. `Streams` remembers the stopped tracks: a request of its app that was on its way doesn't bring one back.

- **A time-out is a row with an end.** Whether it lasts is asked of the clock and the database each time someone writes, starts a stream or gets a pass, so a restart changes nothing. Once it's saved, LiveKit is told they may send nothing, and their streams end; their seat stays. A stream that was starting at that very moment is ended by its own request, which asks again once it's on the list.
- **It ends on time by itself:** `TimeOutEnds` waits for each one's end, and for all of them again when the API starts. Then LiveKit is told what they may send now, the row goes, and its person and the room's owner and moderators are told. One that was made longer is waited for again.
- **A ban takes them out as leaving does,** and every way in asks first: an invite, the fixed link, asking, and an invite sent with a request for access. Whoever connects to the video with a pass from before it is put out as soon as LiveKit says they're there.
- **A ban is told once.** Its row says when an app of its person showed it (`seen_at`). Until then it's in each snapshot, so it reaches them also when no app was open, or when one lost the event.
- **Disconnecting changes only memory.** It isn't a choice of the person's (`Moves`), so it makes none of their apps' newer requests old; a request to go in that was done already doesn't bring them back when it's repeated.

### A room handed over or deleted by an admin

`AdminRooms` does both with the room held, and uses what's there for an owner who leaves Xovê: who comes next is one rule (`RoomService.next`), for the admins' list, for handing over and for an owner who is gone. `RoomChanged` says that an admin did it, and the hub passes that on to everyone in the room.

### A restricted room

`AdminRooms` restricts a whole room, with the room held, and `Restrictions` says what it's restricted from now: asked of the database every time, by the clock, as a time-out. So one that was just made counts for whatever comes after it, also after a restart.

- **Every way in asks with the room held** (`RoomService.mustTakePeople`): making and using an invite, asking, letting someone in. Going in does too, so someone going in while the room is closed is refused, or is put out right after.
- **What may be sent** (`LiveRooms.maySend`) has no screen and no camera without sharing, and nothing in a closed room. LiveKit is told at once for everyone with a seat, and again for whoever joins with an older pass. A stream that started in between is taken off when its request looks again.
- **Closed**, its video is closed in LiveKit too, for who has no seat here but is still connected, and closed again when the API starts.
- **It ends on time by itself:** `RestrictionEnds` waits as `TimeOutEnds` does, also after a restart. Its members are told, and who is inside gets back the right to send, never a stream.

## Memory and the database

| Where | What | Why there |
| --- | --- | --- |
| **PostgreSQL** | Users, their status, codes and profiles, images, access requests, sessions, the rooms people create with their members, bans and time-outs, when people were live in them, and the totals of what each person did there | It must survive restarts and deploys: who's a member, who's signed in, who they say they are |
| **Kafka** | The events of the last hour | They only carry changes between the API's parts; nothing reads them later, so the broker keeps no volume |
| **The API's memory** | Seats and the queue (`RoomSeats`), when each person last chose where to be (`Moves`), live streams (`Streams`), each with its newest still, who looks at which (`Stills`), who watches what (`Watching`), for today's room and for each room people went into (`LiveRooms`), all by code; the names and pictures of who came in (`PeopleDirectory`); the searches of the last minute (`SearchLimit`); when each person wrote to a chat in the last minute, without the text (`SentLately`), and how often they reacted, or said they're writing, in the last 10 seconds; of each room's last messages, how they start and their reactions, for at most 12 hours (`Remembered`); what each person did since the last minute (`Counting`), and what time it is where they are; the open event streams (`EventHub`) | It changes every second, means something only while people are connected, and there is one API instance for a handful of people: nothing worth writing down |

**What a restart loses.** A new version of the API (every API deploy, never a web deploy) starts with an empty room. The old one closes every event stream as it stops; the pages open theirs again on the new one and bring the room back on their own:
- each room page whose snapshot shows no seat asks for it again, sending its LiveKit connection: LiveKit doesn't report that connection joining again, so this confirms the seat;
- each page still sending a screen or camera registers it again; re-registered streams count as started then, so "longest sharing" restarts from that order. If the stream places filled up meanwhile, the page stops sending; any other failure is tried again at its next snapshot;
- what people watch is reported again within a second.

It also forgets who moved when, so a request to go into a room that says it was made before the restart is refused ([API](api.md#requests-that-arrive-late)); the app asks again if it's still wanted.

Sessions are in the database, so nobody is signed out.

**Counting what people do.** Each room says what goes on in it whenever something may have changed, and between two changes nothing was different: so `Counting` gives the time since the last one to whoever it belongs to. The API measures it all itself, but for how long someone talked.

- **Streamed** is being live while someone else in the room watches; **watched** is having someone else's stream on. A screen with a camera, or ten people watching, count once. Someone whose program isn't connected counts nothing, and nobody is watched by them.
- **A time in a row** goes on after up to 5 minutes without it, which aren't counted. Being live again within them is the same stream.
- **Once a minute, and when the API stops, `Counts` adds it to the database,** each person's in one transaction. Without the database it waits in memory for the next minute. A restart loses nothing that was counted; a crash, up to the last minute. What isn't counted is the time the API was down.
- **What the database has already isn't counted again:** rooms made, rooms someone is in, people who came in with their invites and profiles they commented on are read from their own tables. `Earned` looks at them right after each may have earned something, in the same transaction, and writes only that it was earned, so it stays when the count falls. What's from before someone was last let into Xovê doesn't count.
- **A founder** had their account made within a month from the day of the first one. It's worked out each time (`Founders`), never written.
- **Only added, never replaced,** so two copies can write at once while one takes over.
- No step adds more than 2 minutes, whatever the clock does.
- **What only the app knows, it says:** which other streams play beside the one on the stage (`also`), whether the room is in full screen and whether its small picture is over another program. They're used for counting alone (`Watched`): the room hears of the stage, as before. An app that says none of it counts as if there were none.
- **For how long someone talked is the app's word,** as the API isn't told who is speaking (`POST …/talked`). So it's held to the time there was for it: since they last said so, came in, came back from a cut connection or may speak, whichever was last, and 2 minutes at most. While they may not speak, nothing. Whether they may is learnt as LiveKit is told (`LiveRooms.toldMaySend`), and asked again each time.

**Names and pictures without the database.** Each stream and each seated person comes with their current name and picture, from `PeopleDirectory`: filled when someone enters the room and updated when they save their profile. A save sends `person.changed` and `profile.changed` at once, so a rename or a new picture reaches every page the moment it's saved, and no event reads the database for it.

**Almost nothing runs on an interval.** Whatever has run out is tidied away when the next deadline comes (scheduled) or when someone asks, by the clock. The only repeated work is each event stream's 25-second comment; every 10 seconds, dropping the stills nobody looks at any more (`Stills`); once a minute, writing down what people did (`Counts`); and, every hour, deleting when people were live over 14 days ago (`Earlier`). The logic is `synchronized` per object: one API instance, so no locks across machines.

**Running two copies.** During a deploy the new version starts next to the old one, each with its own memory and both on the same Kafka; each copy tells its own pages only its own events. The old one keeps serving until the new one is healthy, then closes its streams, and the room moves over as above.

## Repository layout

Split out of the original `xove` repo with its history: a commit's `(Hbrauveres/xove#n)` is that repo's pull request (the web app's repo is now [`xove-web`](https://github.com/Hbrauveres/xove-web)).

```
src/main/java/dev/hbrauveres/xove/   one package per module (above)
src/main/resources/application.yml   settings, read from environment variables
src/main/resources/db/migration/     Flyway migrations (Data model)
src/test/java/…                      the tests (Testing)
Dockerfile          the image: built with Maven, run on a JRE as a non-root user
compose.yaml        the API on its own, as servers deploy it
compose.local.yaml  adds a throwaway database and Kafka, locally and in the checks
.github/workflows/  the commit checks (ci.yml), the stage release (stage.yml),
                    the production release (release.yml), and the deploy both call (deploy.yml)
```

## Data model and security

- The tables, their relations and how a migration stays compatible: [Data model](data-model.md).
- Sign-in, sessions, CSRF, admins, LiveKit tokens and webhooks, and the known trust boundaries: [Security](security.md).
