# Claude Instructions for sync-backend

## Testing Requirements

When implementing new features that need tests or modifying existing code:

1. **Create new tests** for any new functionality
2. **Review existing tests** for necessary adjustments when modifying code
3. **Run `./gradlew test`** to verify all tests pass before completing

## Architecture

Package layout under `com.lifted` (see README "Project Structure"):

- `endpoint` - Ktor routes; transport only (parse, build messages, send/broadcast, map to DTOs); talks only to services
- `service` - Business rules (e.g. `RoomService`: code generation, sanitization, URL validation, state changes); works with models
- `data/repository` - Storage only, no business rules (e.g. `RoomRepository` holds the rooms and the user → room index in memory)
- `plugin` - Ktor plugin configuration
- `di` - Koin setup (`appModule`); inject in routes via `val x by inject<X>()`
- `data/model` - Domain models
- `data/dto` - `@Serializable` DTOs
- `data/websocket` - WebSocket messages and parser

Conventions:

- One class per file.
- The test tree mirrors the main tree.
- Call direction is `endpoint → service → repository`. Endpoints never use repositories directly; repositories never call services.
- Service operations that can fail in more than one way return a sealed result (e.g. `NavigateResult`) instead of throwing; WebSocket handlers map it to an `ErrorMessage`.
- `RoomRepository` changes a room's users inside `rooms.computeIfPresent(...)` so join and delete-if-empty cannot interleave.
- Settings are read only in `Application.module()` and passed on as parameters; no config access or `System.getenv` elsewhere. Environments differ by config file, not by checking `ktor.development`.
- Keep `CHANGELOG.md` up to date for user-visible and architectural changes.

## Dependency Injection (Koin)

- Register new services and repositories as `single { ... }` in `appModule` (`di/Koin.kt`); constructor dependencies via `get()` (e.g. `single { RoomService(get()) }`).
- Services and repositories are classes, not `object`s, so every test can create a fresh instance.
- Unit tests instantiate classes directly (e.g. `RoomService(RoomRepository())`, or with a MockK repository); no Koin needed.
- Integration tests that need to seed state take the instance from Koin and start the app before the first request:
  ```kotlin
  lateinit var roomService: RoomService
  application { module(); roomService = get() }
  startApplication()
  ```

## Test Structure

- `service` - Unit tests for services
- `data/repository` - Unit tests for repositories
- `data/model` - Unit tests for model logic (e.g. `Platform.matchesUrl`)
- `data/websocket` - Unit tests for WebSocket message parsing
- `endpoint` - Integration tests for endpoints
- `di` - Koin module tests

## Test Frameworks

- **Kotlin Test** - Assertions and test annotations
- **Ktor Test Host** - HTTP and WebSocket integration testing
- **MockK** - Mocking dependencies
