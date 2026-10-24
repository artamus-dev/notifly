# Conventions

Style baseline is `kotlin.code.style=official`. Android lint is available;
match surrounding code rather than reformatting.

## Layering

Data → Domain → Presentation. `domain/` is pure Kotlin: no `android.*`, no
Compose, no Room imports. Repository **interfaces** live in
`domain/repository`, implementations belong in `data/repository`. DAOs/entities
must never escape past a repository — map to domain models.

## KMP source sets

- `commonMain` must stay platform-free. Notification capture goes through
  `domain/source/TransactionSource`; other platform services use existing
  expect/actual declarations. Keep Android APIs in `androidMain`.
- Naming trap: `expect val androidModule` in `commonMain/di/Modules.kt` has an
  `actual` in **both** `androidMain` and `iosMain`. The name says "android" but
  it is the generic platform module. Do not add a parallel `iosModule`.

## Documentation style

KDoc on a type explains *why the rule exists*, in the user's language, not what
the code does — e.g. `RawCapture` carries the privacy contract, `Transaction`
explains what each status does to the balance. Preserve those blocks when
editing; they are the spec. Inline comments are rare and mark hazards
(notification dedupe, record-before-parse ordering).

## Parser

- `NotificationParser` uses on-device rules and regex, with an optional confident
  direction hint from the local classifier. Notification text stays on-device;
  preserve the amount and transaction-evidence checks when extending parsing.
- `ParseOutcome` is a sealed interface: `Parsed(draft, reason)` or
  `Unrecognized(reason)`. `reason` is plain language shown to the user in the
  notification log — write it for a human, not a developer.
- Per-field `Confidence` (amount/direction/merchant). `TransactionDraft.needsReview`
  is derived: low amount or direction confidence, or `TRANSFER`.
- `toMinorUnits` is string maths only. Never introduce `Double`/`Float` into a
  money path, including intermediates.

## Compose / theming

- Five palettes in `NotiflyPalette`: four seeded (Ube brand, Evergreen, Slate,
  Clay) with light/dark schemes generated into `Color.kt`, plus `Wallpaper`,
  derived at runtime from the system's dynamic colour. Each provides a
  `NotiflyAccents` (income/expense) record, because MD3 has no income/expense
  roles. Reach them via `MaterialTheme.accents` (a `staticCompositionLocalOf`),
  never a literal.
- For colour changes, follow the Design source section of
  `docs/agents/project.md`: update `tools/generate_colors.py` and regenerate
  `Color.kt`. Figma is a visual reference.

## Tests

`commonTest` uses `kotlin.test` with backticked descriptive test-function names.
`NotificationParserTest` mirrors the seeded log from the old prototype (removed in `3cbed37`); add a
case there for every real-world misparse.
