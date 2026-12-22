# LiftedSync Backend

WebSocket server for synchronized video playback across YouTube, Netflix, Amazon Prime Video, and Crunchyroll.

## Overview

This backend maintains authoritative, in-memory room state for real-time video synchronization. It handles room creation and membership, projects live playback timestamps for playing rooms, versions every state mutation monotonically, validates navigation/platform URLs, and broadcasts updates to connected clients.

## Technology Stack

- **Kotlin** (JVM 25 / Eclipse Temurin 25)
- **Ktor 3.x** - Asynchronous web framework
- **WebSockets** - Real-time bidirectional communication
- **kotlinx.serialization** - JSON serialization
- **Netty** - Server engine
- **Koin** - Dependency injection
- **Gradle 9** - Build tool with Kotlin DSL
- **Docker** & **Caddy 2** - Containerized deployment with automatic TLS

## Project Structure

```
src/main/kotlin/com/lifted/
├── Application.kt              # Entry point, module configuration
├── di/
│   └── Koin.kt                 # Koin setup and dependency definitions
├── plugin/
│   ├── Auth.kt                 # Admin Basic Auth setup
│   ├── HTTP.kt                 # CORS configuration
│   ├── Sockets.kt              # WebSocket configuration (15s ping/timeout, 64 KB max frame)
│   └── Serialization.kt        # JSON serialization setup
├── endpoint/
│   ├── AdminRoutes.kt          # Admin HTTP endpoints
│   ├── StatusRoutes.kt         # Health and version HTTP endpoints
│   └── RoomRoutes.kt           # WebSocket endpoint handlers
├── data/
│   ├── repository/
│   │   └── RoomRepository.kt   # In-memory room storage + user → room index
│   ├── dto/
│   │   ├── RoomCountDto.kt     # Room count (admin API)
│   │   ├── RoomDto.kt          # Serializable room representation (admin API)
│   │   └── UserDto.kt          # Serializable user representation
│   ├── model/
│   │   ├── Platform.kt         # Supported streaming platforms + host-checked matchesUrl()
│   │   ├── VideoState.kt       # Playing / paused state
│   │   ├── Room.kt             # Room domain model, liveTime() & toDto() mapper
│   │   └── User.kt             # User domain model + toDto() mapper
│   └── websocket/
│       └── Messages.kt         # WebSocket messages and MessageParser
└── service/
    ├── ChangePlatformResult.kt # Result of RoomService.changePlatform()
    ├── NavigateResult.kt       # Result of RoomService.navigate()
    └── RoomService.kt          # Room rules: create, join, leave, update, navigate, changePlatform

src/test/kotlin/com/lifted/      # Mirrors src/main
├── di/
│   └── KoinTest.kt             # Verifies the Koin module
├── data/
│   ├── repository/
│   │   └── RoomRepositoryTest.kt # Unit tests for room storage & membership index
│   ├── model/
│   │   └── PlatformTest.kt     # Unit tests for platform URL host validation
│   └── websocket/
│       └── MessageParserTest.kt # Unit tests for message parsing
├── endpoint/
│   ├── AdminRoutesTest.kt      # Integration tests for admin endpoints
│   ├── StatusRoutesTest.kt     # Integration tests for HTTP endpoints
│   └── RoomRoutesTest.kt       # Integration tests for WebSocket
└── service/
    └── RoomServiceTest.kt      # Unit tests for room rules & input sanitization
```

### Layers

```
endpoint  →  service  →  repository
```

- **Endpoint** — Transport only: parses WebSocket messages, builds and sends/broadcasts responses, maps models to DTOs. Talks only to services.
- **Service** (`RoomService`) — Business rules: 4-letter room code generation (retried on collision), case-insensitive joining, hostname-based URL validation, input sanitization (usernames, URL length, finite timestamps), live playback time projection, monotonic `stateVersion` increments, navigation resets, and cross-platform switching. State changes on a room are synchronized and atomic; multi-error operations return sealed results (`NavigateResult`, `ChangePlatformResult`).
- **Repository** (`RoomRepository`) — Storage only, no business rules: holds the rooms and the user → room index in memory, inserts rooms (rejecting taken IDs), adds/removes memberships, and deletes a room once its last user leaves. Membership changes run inside `rooms.computeIfPresent(...)` so a join and the delete-if-empty cannot interleave.

### Server-Authoritative Room State

Each `Room` tracks `platform`, `currentState`, `currentTime`, `updatedAt`, and a monotonically increasing `stateVersion`:

- Every state change (`updateState`, `navigate`, `changePlatform`) updates `updatedAt` and increments `stateVersion` atomically under `synchronized(room)`.
- When a room is `PLAYING`, `Room.liveTime(now)` projects the elapsed playback position (`currentTime + (now - updatedAt) / 1000.0`) so late joiners immediately land on the live timestamp.
- Outgoing `room_joined`, `sync_update`, and `platform_changed` messages include `updatedAt`, `serverTime`, and `version` so clients can compensate for transit age and discard stale updates.
- Failed sends to a closing peer do not drop the sender's WebSocket coroutine.

### Data Layer Conventions

- **Model** (`data/model`) — Domain classes used internally (e.g. `User` holds its `WebSocketSession`).
- **DTO** (`data/dto`) — `@Serializable` classes sent over the wire.
- One class per file.

### Dependency Injection

[Koin](https://insert-koin.io/) is installed in `Application.module()` via `configureKoin()` (`di/Koin.kt`). Repositories and services are defined as singletons in `appModule`; repositories are injected into services via their constructor, services into routes:

```kotlin
val appModule = module {
    single { RoomRepository() }
    single { RoomService(get()) }
}
```

```kotlin
fun Route.adminRoutes() {
    val roomService by inject<RoomService>()
    // ...
}
```

To add a service or repository, create it as a class in `service/` or `data/repository/` and register it in `appModule` with `single { ... }`; constructor dependencies are resolved with `get()`.

## Changelog

See [CHANGELOG.md](CHANGELOG.md).

## Development

```bash
# Run the server in development mode
./gradlew run

# The server starts at ws://localhost:8080/ws
```

## Production Build

```bash
# Build a fat JAR with all dependencies
./gradlew clean buildFatJar

# Run the production JAR
java -jar build/libs/sync-backend-all.jar
```

## Deployment

The backend is built locally and deployed as a pre-built JAR to the server via `deploy.ps1`. This avoids compiling on the resource-constrained server (1GB RAM, 1 CPU).

```powershell
# Deploy from the backend directory
.\deploy.ps1
```

The script does the following:
1. Builds the fat JAR locally (`clean buildFatJar`)
2. Stops running containers on the server
3. Cleans the remote folder and restores `.env`
4. Uploads `app.jar`, `Dockerfile`, `Caddyfile`, `docker-compose.yml`
5. Runs `docker compose up -d --build` on the server (using `eclipse-temurin:25-jre-alpine`)

### Server Details

- **Production URL:** `wss://liftedgang.de/api/ws` (`/api` prefix stripped by Caddy reverse proxy)
- **Server path:** `/opt/sync-backend`

### Docker Commands

```bash
cd /opt/sync-backend

# Start services
docker compose up -d --build

# Stop services
docker compose down

# Restart services
docker compose restart

# Remove all unused images, containers, networks and build cache
docker system prune -a

# Show resource usage of running containers (CPU, memory, etc.)
docker stats --no-stream
```

### Logs

```bash
docker compose logs -f           # All services
docker compose logs -f backend   # Backend only
docker compose logs -f caddy     # Caddy only
```

### Configuration

`src/main/resources/application.yaml` defaults to `development: true` for local runs; `Dockerfile` overrides `-Dktor.development=false` in production (where admin credentials come from `ADMIN_USERNAME` and `ADMIN_PASSWORD` environment variables):

```yaml
ktor:
    application:
        modules:
            - com.lifted.ApplicationKt.module
    deployment:
        port: 8080
    development: true
    admin:
        username: "admin" # only used when development: true
        password: "admin"

app:
    version: ${appVersion}
```

## HTTP Endpoints

| Method & Path | Auth | Description |
|---------------|------|-------------|
| `GET /health` | None | Returns `OK` |
| `GET /version` | None | Returns the application version (`gradle.properties`) |
| `GET /admin/rooms/count` | Basic Auth | Returns active room count |
| `GET /admin/rooms` | Basic Auth | Returns all active rooms and their users |

## WebSocket Protocol

### Endpoint

- **Development:** `ws://localhost:8080/ws`
- **Production:** `wss://liftedgang.de/api/ws`

Connection settings (`Sockets.kt`): `pingPeriod = 15s`, `timeout = 15s`, `maxFrameSize = 64 KB`.

### Client -> Server Messages

| Type | Payload | Description |
|------|---------|-------------|
| `create_room` | `userName`, `platform`, `currentTime` (optional) | Create a new room (paused at `currentTime`, default `0.0`) |
| `join_room` | `roomId`, `userName` | Join an existing room (4-letter code, case-insensitive) |
| `video_update` | `state`, `currentTime` | Update room playback state and broadcast to other users |
| `heartbeat` | (none) | Keep-alive (silently ignored; keeps Chrome MV3 service workers alive) |
| `leave_room` | (none) | Leave the current room |
| `navigate` | `url` | Navigate the room to a new video (URL host must match room platform; resets to paused at `0.0`) |
| `change_platform` | `platform`, `url`, `currentTime` (optional) | Switch room platform, pause everyone at `currentTime`, and navigate other users to `url` |

### Server -> Client Messages

| Type | Payload | Description |
|------|---------|-------------|
| `room_created` | `roomId` | Room was created |
| `room_joined` | `roomId`, `platform`, `state`, `currentTime`, `users`, `updatedAt`, `serverTime`, `version` | Full room state (with live elapsed `currentTime` when playing) |
| `sync_update` | `state`, `currentTime`, `fromUserId`, `updatedAt`, `serverTime`, `version` | Versioned video state update from another user (or navigate reset) |
| `user_joined` | `userName`, `userCount`, `users` | User joined the room |
| `user_left` | `userName`, `userCount`, `users` | User left the room |
| `navigate_update` | `url`, `fromUserId` | Navigate synced tabs to a new video URL |
| `platform_changed` | `platform`, `state`, `currentTime`, `fromUserId`, `updatedAt`, `serverTime`, `version` | Room switched to a new platform with updated state snapshot |
| `error` | `code`, `message` | Error occurred (`INVALID_MESSAGE`, `ROOM_NOT_FOUND`, `INVALID_URL`) |

### Example Messages

Create a room:
```json
{"type": "create_room", "userName": "Alice", "platform": "youtube", "currentTime": 0.0}
```

Join a room:
```json
{"type": "join_room", "roomId": "ABCD", "userName": "Bob"}
```

Send video update:
```json
{"type": "video_update", "state": "playing", "currentTime": 125.5}
```

Switch room platform:
```json
{"type": "change_platform", "platform": "netflix", "url": "https://www.netflix.com/watch/12345", "currentTime": 42.0}
```

## Gradle Tasks

| Task | Description |
|------|-------------|
| `./gradlew run` | Run the server |
| `./gradlew build` | Build everything |
| `./gradlew buildFatJar` | Build executable JAR with dependencies |
| `./gradlew test` | Run tests |
