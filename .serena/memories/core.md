# Notifly — core

Android-first personal finance tracker. Transactions come from parsing
notifications of allow-listed apps, on-device. KMP + Compose Multiplatform.

**`AGENTS.md` and `CLAUDE.md` hold the same non-negotiable invariants** (privacy, money
as `Long` centavos, NEEDS_REVIEW defaults, colour source, platform boundary).
Do not duplicate them here — read it, don't re-derive it.

## Serena tooling status

Activate the project and check the currently available Serena tools. Earlier
sessions had Kotlin language-server startup failures; do not assume that old
failure still applies. If Serena is unavailable or fails, use the permitted
filesystem tools and state the limitation. Logs: `~/.serena/logs/<date>/`.

## Source map

- `app/` — Android entry point only. `MainActivity`, `NotiflyApplication` (Koin
  start), `service/NotificationCaptureService` (the NotificationListenerService).
- `shared/src/commonMain/kotlin/ph/notifly/`
  - `domain/model/` — `Transaction`, `RawCapture`, `AllowedApp` + enums
    (`TransactionType`, `TransactionStatus`, `CaptureResult`).
  - `domain/repository/` — pure domain repository interfaces.
  - `domain/source/TransactionSource` — THE platform boundary interface.
  - `data/parser/` — `NotificationParser` + `ParseOutcome`/`TransactionDraft`.
  - `data/local/` — Room entities, DAOs, and `AppDatabase`.
  - `data/repository/` — repository implementations.
  - `ui/theme/` — generated `Color.kt`, `Theme.kt`, `Type.kt`. Update colours
    through `tools/generate_colors.py`, which contains seeds and brand swatches.
  - `ui/` — implemented Compose screens and presentation state.
  - `di/Modules.kt` — `sharedModule` + `expect val androidModule`.
- `shared/src/androidMain/` — `NotificationTransactionSource`, Koin actual.
- `shared/src/iosMain/` — `IosTransactionSource` (reports unavailable, correct),
  Koin actual. No `iosApp/` Xcode project exists and none should be created.
- `shared/src/commonTest/` — `NotificationParserTest`, the parser regression net.

## State of the build

The wrapper, database, repositories, screens, and notification listener are
implemented. `docs/IMPLEMENTATION_STATUS.md` tracks remaining verification and
backend gates; implementation does not prove device verification passed.
Cloud authentication and sync delivery remain unconfigured.

`DESIGN.md` is the design system; the app's demo
mode (seeded fake data) is the behavioural reference. The old
`docs/prototype.html` was removed in `3cbed37`.

## Further memories

- Languages, plugins, dependency catalog and build requirements:
  `mem:tech_stack`
- Gradle/test/build commands, Windows shell specifics, wrapper facts:
  `mem:suggested_commands`
- Code style, KMP source-set rules, parser/theme/DI patterns and naming traps:
  `mem:conventions`
- What to run and what to grep for before calling a change done:
  `mem:task_completion`
