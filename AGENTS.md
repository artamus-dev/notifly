# Notifly

Android-first personal finance tracker using Kotlin Multiplatform and Compose.
Notifications are parsed on-device only from explicitly allowed apps.

## Invariants

- Raw notification bodies and shared images stay on-device and out of logs/network
  payloads. Only confirmed transactions may sync; OCR images are not persisted.
- Parsed transactions start `NEEDS_REVIEW`, except transfers between own accounts
  (user-triggered), which are `CONFIRMED` on capture; pending rows never change the headline
  balance. Missing amounts remain unrecognized; never invent financial values.
- Money uses `Long` minor units. Animate presentation while retaining exact values.
  `python tools/check_money.py` enforces direct lossy conversions and animations.
- Tests use isolated fake/demo data. On a real-data device, create `[TEST]` rows
  and delete only those rows afterwards.
- Compose colors come from `MaterialTheme.colorScheme` or `MaterialTheme.accents`.
  Literal palette values belong only in `ui/theme/Color.kt`; scoped platform XML
  exceptions are in `docs/agents/project.md`.
- Production Android types belong in `androidMain`. Capture uses `TransactionSource`;
  shared-image capture uses `SharedImageSource`. iOS notification capture is
  unavailable by platform design. Keep declared iOS targets; no Xcode app yet.
- Domain is pure Kotlin. Repository interfaces live in domain, implementations in data.

## Before work

- Emulator ownership: already-running devices are occupied unless explicitly assigned
  by the user or verified as this session's claim. Before launch, install, input,
  screenshots or shutdown, follow the claim workflow in `docs/agents/workflow.md`.
  Agent AVD names and absent instrumentation are not permission to take a device.

- Before investigating unexpected behavior, read the known issues digest in `docs/agents/workflow.md`,
  then the full `KNOWN_ISSUES.md` entry.
- Before taking a known issue, `git fetch` and run `python tools/claims.py KI-NNN` to see
  whether another session's handoff already claims it; name the KI IDs you take in your handoff.
- Run `python tools/setup_agent.py` before the first commit in a worktree; it sets
  repository-local verified GitHub noreply identity. Run with `--check` before committing.
- Before opening a PR or marking one ready, check the Actions minutes used this month and set
  `SKIP_UI_EVIDENCE` to match: steps under Actions minutes in `docs/agents/workflow.md`.
- Follow session handoff rules supplied by the environment. Keep one authoritative
  current-state section; put superseded history below it. Recovery and delegation
  status criteria are in `docs/agents/workflow.md`.

## Navigation

- T3 tools, delegation recovery and waiting for child work: read `docs/agents/t3-tools.md`.
- Performance audits or optimization: read `docs/agents/performance.md` for deterministic checks and synthetic profiling.
- MCP/Serena setup or failures: read `docs/agents/serena.md`.
- UI changes: read `DESIGN.md`; then `docs/agents/project.md` for palette generation,
  scoped XML exceptions and platform boundaries. Project rules override generic skills.
- Lists: read `docs/MD3_LIST.md` before any list change; reuse `TransactionRow` patterns.
- Icons: follow `docs/MD_ICONS.md`; use generated Material Symbols resources.
- Spelling and UI copy: American English in prose, comments, UI copy and new identifiers;
  wording rules are in `DESIGN.md` under Copy.
- User-facing strings and Filipino translation: read `docs/LOCALIZATION.md` before adding
  or changing UI copy in localized flows.
- Database migrations, worktree switching, builds, tests, device recovery, screenshots,
  delegation, handoffs and PRs: read `docs/agents/workflow.md`.
  Use pinned dependencies and the committed wrapper.
- Unfixed bugs or accepted visible limitations: use `KNOWN_ISSUES.md` format and
  next unused ID. Move fixed entries to Resolved with release version; preserve history.
- Security reviews or changes to lock, backup, capture, export or telemetry code: read
  `docs/agents/security.md` first; it lists the deliberate controls and where they live.
- Transaction-type semantics (expense vs transfer, cards, installments, bills, debts, goals):
  `docs/RECORDING_GUIDE.md`; update it when that behavior changes.
- Release work: read `docs/PLAY_STORE.md`. Self-hosted LAN sync exists
  (`AndroidServerSync`, `ServerHttp`; contract: server repo `docs/PROTOCOL.md`). Queue
  activity alone is not delivery; only a server 200 is. Hosted cloud sync is unconfigured.
- Issues (GitHub Issues): `docs/agents/issue-tracker.md`; labels: `docs/agents/triage-labels.md`;
  domain terminology/ADRs: `docs/agents/domain.md`.
