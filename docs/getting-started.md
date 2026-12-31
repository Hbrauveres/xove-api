# Getting started

How to run the API on your own machine. On Windows, do all of this inside WSL.

## Prerequisites

| Tool | Version | Why |
| --- | --- | --- |
| Git | any recent | |
| JDK | 21 (Temurin recommended) | The Maven wrapper (`./mvnw`) downloads Maven itself |
| Docker | Docker Desktop with WSL integration, or Docker Engine on Linux | The tests start a real PostgreSQL and Kafka with Testcontainers; the API with a database runs in Compose |

## Clone

```bash
git clone https://github.com/Hbrauveres/xove-api.git
cd xove-api
```

## Settings

The API reads its settings from environment variables (the table at the end). The maintainers export them into each new terminal with their private tools, the same way the servers get theirs; nothing is written to disk. Anyone else sets the same variables by hand: a Google OAuth client, a local PostgreSQL, a local Kafka and a LiveKit server (step 4 below).

## Run the API

**1. A database**, a throwaway container:

```bash
docker run -d --name xove-dev-db -p 5432:5432 \
  -e POSTGRES_DB="$POSTGRES_DB" -e POSTGRES_USER="$POSTGRES_USER" -e POSTGRES_PASSWORD="$POSTGRES_PASSWORD" \
  postgres:17-alpine
```

An older `xove-dev-db` made with another password won't accept the new one: remove it first (`docker rm -f xove-dev-db`).

**2. Kafka**, which carries the API's events to the open pages ([Events](events.md)), a throwaway single node:

```bash
docker run -d --name xove-dev-kafka -p 9092:9092 apache/kafka:4.4.0
```

With `KAFKA_BOOTSTRAP_SERVERS=localhost:9092` exported (the API reads it as `SPRING_KAFKA_BOOTSTRAP_SERVERS`, or finds `localhost:9092` by itself). Without Kafka the API starts, but `/api/health` says `DOWN` and no change reaches the pages.

**3. Start it:**

```bash
./mvnw spring-boot:run          # http://localhost:8080/api/health
```

Flyway creates the tables on the first start. Your email in `ADMIN_EMAILS` makes you an admin and a member. The Google client must allow `http://localhost:5173`, the web app's address, where sign-in comes back.

With the web app running too (see [`xove-web`'s Getting started](https://github.com/Hbrauveres/xove-web/blob/main/docs/getting-started.md)), open http://localhost:5173, sign in with Google, and you land in the room.

**4. Video (optional).** Sharing needs a LiveKit server. `livekit.local.yaml` runs one that only this PC reaches, with your dev key pair:

```bash
docker compose -f livekit.local.yaml up -d
```

It wants `LIVEKIT_API_KEY` and `LIVEKIT_API_SECRET` exported, the same the API runs with, and the API's `LIVEKIT_URL` is `ws://localhost:7880`. Restart the API if it started without them. Without LiveKit everything works except video, and the room shows "Video offline".

As on the servers, LiveKit tells the API who joins and who leaves (its webhooks, to port 8080 on this PC): a sharer whose browser crashes leaves the list by themselves, about 20 seconds later.

An older `xove-dev-livekit`, started with `docker run`, keeps the name: remove it first (`docker rm -f xove-dev-livekit`).

**Video over TCP.** Some networks block UDP, and video then goes over TCP. On Windows, TCP doesn't work with the address the file announces by default (`127.0.0.1`): Windows refuses it to WebRTC. Announce the PC's address on the WSL network instead, which other machines can't use either; `LIVEKIT_FORCE_TCP` leaves UDP out:

```bash
LIVEKIT_NODE_IP=$(ip route show default | awk '{print $3}') LIVEKIT_FORCE_TCP=true \
  docker compose -f livekit.local.yaml up -d
```

Run the first command again to go back. This is for WSL's default network (NAT), where the address changes when the PC restarts. With mirrored networking the command gives your router's address, and doesn't work.

## Run it in Docker with a database

`compose.yaml` is the file the servers deploy; `compose.local.yaml` adds a throwaway database and Kafka (on servers both run outside this repo). With the variables exported above, `POSTGRES_HOST=db` and `KAFKA_BOOTSTRAP_SERVERS=kafka:9092`:

```bash
docker network create web                  # once; shared with the reverse proxy on servers
docker network create "xove-${APP_ENV}-db"  # once; the database's private network
docker network create "xove-${APP_ENV}-kafka"  # once; Kafka's private network
docker compose -f compose.yaml -f compose.local.yaml up -d --build
docker compose -f compose.yaml -f compose.local.yaml ps
```

Its database and Kafka are named `xove-${APP_ENV}-db` and `xove-${APP_ENV}-kafka`, like the ones `docker run` started under "Run the API" when `APP_ENV` is `dev`: stop those first (`docker stop xove-dev-db xove-dev-kafka`), or use another `APP_ENV`. This is mainly useful to check that the image builds and starts healthy; the checks' "Validate build" does the same.

## Environment variables

| Name | Used by | Meaning |
| --- | --- | --- |
| `APP_ENV` | Compose | `stage`, `prod`, or anything locally; goes into container names |
| `IMAGE_TAG` | Compose | Which published image version to run; set by the deploy script, per app. Unset means "build locally" |
| `POSTGRES_HOST` | Compose | Where the database is, for the API's `SPRING_DATASOURCE_URL`: on servers the database's host on its private network, with `compose.local.yaml` `db`. Run directly, the API reads `SPRING_DATASOURCE_URL` itself |
| `POSTGRES_DB`, `POSTGRES_USER`, `POSTGRES_PASSWORD` | db, api | Database name and credentials |
| `KAFKA_BOOTSTRAP_SERVERS` | Compose | Where the environment's Kafka is, for the API's `SPRING_KAFKA_BOOTSTRAP_SERVERS`: on servers the broker on its private network, with `compose.local.yaml` `kafka:9092`. Run directly, the API reads `SPRING_KAFKA_BOOTSTRAP_SERVERS` (default `localhost:9092`) |
| `GOOGLE_CLIENT_ID`, `GOOGLE_CLIENT_SECRET` | api | Google OAuth client |
| `ADMIN_EMAILS` | api | Comma-separated admin emails |
| `XOVE_APP_LINK` | api | The link that opens this environment's desktop app from the browser, as in `xove://`: small letters, digits and hyphens, a different one per environment; defaults to `xove`. Anything else stops the API at start-up |
| `LIVEKIT_URL` | api | Address browsers use to reach LiveKit (`wss://…` on servers) |
| `LIVEKIT_API_URL` | api | Address the API itself calls LiveKit at, to take someone out of a room's video, or say what they may send there. `LIVEKIT_URL`'s host when not set |
| `LIVEKIT_API_KEY`, `LIVEKIT_API_SECRET` | api | The pair shared with that environment's LiveKit: the API signs tokens with it, LiveKit checks them and signs its webhooks. Secret ≥ 32 characters |
| `LIVEKIT_ROOM` | api | This environment's room, a different one per environment; defaults to `xove` |
| `XOVE_API_DOCS` | api | `true` serves the API's OpenAPI description at `/api/docs` and its page at `/api/docs/ui` ([API](api.md#reading-the-description)). Off by default, and on the servers |
| `XOVE_ROOM_SEATS` | api | People in the room at once, sharers included: 1 to 20 (fewer on a test environment, to try the queue); defaults to 20. Anything else stops the API at start-up |
| `XOVE_STREAM_PLACES` | api, web | Streams (screens and cameras) live at once: 1 to 6; defaults to 6. A setting both apps share; anything else stops the API at start-up |
| `XOVE_SCREEN_QUALITIES`, `XOVE_CAMERA_QUALITIES` | api, web | The qualities offered, best first, as `name:Mbit/s` (1080p, 720p, 480p; a camera up to 720p); default `1080p:12,720p:3.5` and `720p:4`. A bad value stops the API at start-up |

Their values live outside this repo, one set per environment. There's no `.env` here: each server builds its own.

## Next

- Run the tests: [Testing](testing.md)
- Open a pull request: [Contributing](../CONTRIBUTING.md)
