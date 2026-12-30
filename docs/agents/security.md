# Security model

Controls that are deliberate. Before you report one as missing or weaken one, read the code
that enforces it. Each line gives the control, where it lives, and why it exists.

## App lock

- PINs are stored as PBKDF2-HMAC-SHA256 with 120,000 rounds and a salt from the platform CSPRNG.
  The PIN itself is never stored. See `PinHash.kt` (`PIN_ITERATIONS`, `pbkdf2`, `pinSalt`) and
  `AppPreferences.setPin`.
- PIN checks use `constantTimeEquals`. Five misses in a row lock entry for 30 s, doubling with
  each lockout since the last correct PIN up to 64 min (`AppPreferences.verifyPin`,
  `MAX_PIN_FAILURES`, `PIN_LOCKOUT`, `MAX_LOCKOUT_DOUBLINGS`). At the cap, five guesses an hour
  make the six-digit space take years. The lockout uses wall-clock time, so someone holding the
  unlocked phone can shorten it by changing the system clock.
- A successful biometric check still asks `lockoutSeconds()` first
  (`LockScreen.kt`, `biometricUnlock`), so biometrics can't skip an active PIN lockout.
- A launch route (launcher shortcut, widget, reminder or finished image import) waits behind the lock
  and opens once after unlock (`NotiflyApp.kt`, `LaunchedEffect(launchRoute, locked)`), so no screen
  or unsaved-changes dialog reacts to it over the lock screen. `ShortcutActivity` is not exported and only
  forwards its route to `MainActivity`, which still applies `safeLaunchRoute`.
- The app re-locks on `ON_STOP` (`NotiflyApp.kt`, `LifecycleEventEffect`). Background the app
  and it locks again.

## Storage and windows

- `EncryptedDatabase` uses SQLCipher 4.19.1 via `SQLiteDriver`; the shared Room schema and iOS
  targets stay unchanged. Android migrates SQLite with a verified encrypted copy before atomic
  replacement; it checkpoints the old WAL before replacement. Never silently recreate a missing
  database key or use the default SQLCipher corruption handler, which may delete data.
- `getRoomDatabase` has no destructive downgrade fallback. Unsupported versions and
  conflicting same-version Room identity hashes fail to open while preserving the ledger
  (`DatabasePreservationTest`). For switching builds and reconciling migrations, follow
  [Database worktrees](workflow.md#database-worktrees); older builds may still contain the fallback.
- `StorageEncryption` wraps a random database passphrase with a device-bound Android Keystore
  AES-256-GCM key. Preferences and Glance budget configuration use the same authenticated
  serializer with distinct file-purpose AAD. Legacy preferences are deleted only after an
  encrypted DataStore commit; interrupted cleanup must not replay stale plaintext settings.
- Storage keys deliberately do not require user authentication: notification capture continues
  while the UI is locked. This is file protection, not a vault against compromise of a running app.
- `SecureWindow`, `MainActivity`, `BudgetWidgetSetupActivity` and `GoalWidgetSetupActivity` set `FLAG_SECURE` (omitted when the app is debuggable, so debug builds can be screenshotted, and when no PIN is set;
  biometrics require a PIN, and an unreadable lock counts as set; `ScreenCaptureGuard` tracks this), hide overlays
  on API 31+, and reject obscured touches. On API 34+ the decor view is
  `ACCESSIBILITY_DATA_SENSITIVE_YES`, so only services declared as accessibility tools (TalkBack,
  Switch Access) can read it; `FLAG_SECURE` does not stop accessibility malware. Popup windows
  (menus, docked search suggestions) are separate windows and do not get this flag. Dialogs inherit window security. Widgets show no
  financial names, counts, dates or progress while private; setup requires fresh authentication.

## Backup and restore (`AppBackup.kt`)

- Export copies the database into a separately encrypted SQLCipher snapshot, blanks
  `raw_captures.body` and `extras`, removes local notification templates, and vacuums it. The portable file has a versioned, ordered,
  chunk-authenticated AES-256-GCM envelope with a required final tag and a PBKDF2-SHA256
  password key (600,000 rounds). Passwords are separate from the app PIN. A manual backup's password is never saved.
- Scheduled backups (`ScheduledBackupRunner`, off by default) are the one exception: the backup password is stored,
  sealed by `StorageEncryption` under its own purpose, in device-local preferences outside the `backup*` lists.
  Turning them off erases it in the same edit. The device key never affects the file, which restores with the password
  alone. A run counts only after `AppBackup.verify`, and only files this installation recorded creating are ever pruned.
  Setup needs the PIN check. See [the decision](../adr/0019-scheduled-backups-keep-a-wrapped-password.md).
- New backups contain no plaintext database temporary file. Explicit legacy ZIP restore must
  temporarily stage the supplied plaintext SQLite file in app-private cache; it deletes that
  file on success or failure and reencrypts the restored database with the destination device key.
- `stage` accepts exactly two zip entries, `DATABASE_ENTRY` and `PREFERENCES_ENTRY`, each with a
  size cap; unknown, directory and duplicate entries are rejected. Authentication is completed
  before SQLite opens a new-format backup. It rejects newer schema versions, triggers and views, and drops
  `room_master_table` so Room validates the full schema rather than trusting a matching
  identity hash. A backup file is untrusted input.
- A save counts only after `AppBackup.verify` reads the written document back through its final
  authenticated chunk with the same password. Any failure deletes the document where the provider
  allows it and records nothing. `lastBackup` is a device-local preference outside the `backup*`
  lists, so a restore cannot forge or reset backup age.
- Restore stages and validates first, then shows `RestorePreview` (counts and last-added dates only,
  no amounts) after the PIN check. Nothing is replaced until the person confirms; cancel, dismissal
  or leaving the screen discards the staged copy, and `AppBackup.clearAbandoned` removes copies a
  killed process left behind, once at process start before any restore can stage.
- `AppPreferences.restore` writes only the keys in the `backup*` lists. PIN, salt and lock keys
  are ignored, so a crafted backup can't set or clear the app lock.
- The manifest sets `allowBackup="false"` and uses `data_extraction_rules`, so cloud and device
  transfer can't copy the database.

## Capture

- The allow-list check uses `sbn.packageName`, which the system supplies and the sending app
  can't spoof (`NotificationCaptureService.toEvent`). Notification text is read only after the
  source accepts the package.
- `InstalledApps.refresh` reconciles package presence on activity resume, with `QUERY_ALL_PACKAGES`
  required on Android 11+. An observed uninstall revokes listening consent without deleting the
  saved app, capture counts, account links or transactions. Selection and setup use the current
  installed snapshot, or saved choices until the first refresh succeeds; catalog recommendations
  remain separate. Replacements that remain installed keep their choices, and newly discovered
  packages start with listening off.
- `NotificationTransactionSource` hashes the system notification key, raw `postedAtMillis`
  and combined title/body. `RawCaptureDao.recordOnce` reserves that fingerprint atomically
  with the capture. Replaying an unchanged posting creates no extra capture; a later posting
  with identical text has a different identity. Use the raw posting time, rather than its display-time fallback.
  Permanent receipts survive raw-log clearing and expiry. For positive posting times before
  the installed package's `lastUpdateTime`, a matching legacy key/body receipt suppresses replay
  after upgrade. A legacy receipt cannot distinguish a replay from a separate identical posting
  before that update. `NotificationCaptureAtomicityTest` covers current and legacy identities.
- Shared-image import is deliberately not allow-list gated: sharing is the user's explicit
  action. `ShareSourceRules.decide` only labels the capture's source app.
- `SharedImageReader.read` treats the URI as hostile. It accepts only `content:` URIs and
  rejects authorities that point at our own provider or resolve to no provider at all.
  `QUERY_ALL_PACKAGES` lets every real provider resolve, so a null result means a forged
  `0@<ours>` authority. The provider's `getType` decides the type, and the reader caps bytes,
  sides and decoded pixels. The byte cap applies to one actual in-memory snapshot, not just
  provider metadata; bounds and image decoding use those same bytes. It never writes the image.
- A detected loan image is the only shared image kept after OCR, in memory only
  (`ReviewImageStore`), until its review is saved or closed, a new share replaces it, or the
  process ends. Its full-screen viewer is a separate window, so it calls `ProtectSensitiveWindow()`
  to follow the app's screen-capture policy.
- `MainActivity` queues one incoming share until unlock and explicit confirmation. A shared
  intent is not proof of user consent. OCR work cannot queue behind an outstanding import.
  External route extras are restricted to published widget, reminder and shortcut routes.
- Goal cover photos are the one stored image: the person picks one with the system photo picker
  (no camera or storage permission). `encodeGoalPhoto` downscales it to 720 px on the long side,
  applies EXIF rotation and re-encodes JPEG q85, which strips EXIF and location. The JPEG is stored
  in `goal_images`, included in local backups, and never synced.
- Parsed, imported and detected income and expense rows start as `NEEDS_REVIEW`
  (`TransactionCsv.decodeEntries`, `decodeBudge`, `TransactionDao`), so untrusted input can't
  move the balance. The exception is transfers between the user's own accounts:
  `TransactionDao.validated` confirms them, and that includes imported transfers.
- Reference/amount/currency matches start as `DUPLICATE` instead, including matching
  transfers. They remain outside balances, progress and sync until explicit atomic
  group resolution; detection never demotes a confirmed match. Normal/bulk
  confirmation cannot bypass resolution (`TransactionDao.saveLocally`). See
  [Duplicate review](../DUPLICATE_REVIEW.md) for the public contract and backup/CSV behavior.
- The app catalog (`AndroidAppCatalog.kt`) is fetched with a bare GET at most daily and carries no
  user data. The remote copy is untrusted: it is capped at 64 KB and 300 apps, must be version 1, and
  invalid packages, types or names are dropped. A catalog only suggests apps and offers accounts; nothing
  is created without the user's confirmation on the setup screen. A bad fetch never replaces the cache.
- Explicit card network plus last four can resolve a unique non-archived card across app links
  for income/expense capture (`resolveAccount`). Both stored fields must match; duplicates and
  conflicting networks stay unresolved. Transfers retain linked-account routing.
- A package's primary account (`Account.primaryApps`, `defaultFor`) catches alerts that name no account
  when several accounts are linked. A contradictory last-four still blocks the fallback
  (`matchAccount`), and a name match wins over the primary. Transfers never use the primary: only a single linked account or an explicit match resolves them.
  Notification capture that would use the primary first takes a unique confirmed-history match for the same
  app and parsed merchant, and prefixes the capture reason with an on-device note naming the account
  (`defaultAccountNote`); a merchant rule's account drops the note.
- Capture trusts the sending package for the allow-list, not the message author. For an app the
  person marks as an unverified messaging source, Android `MessagingStyle` sender labels can be
  blocked per app; a notification is dropped before its text is read if any included sender matches.
  This is exact label filtering, not identity verification: another person can spoof the displayed
  name. Review rows from marked apps carry an unverified-source badge and still require confirmation
  (KI-030). Sender labels and settings remain local; no notification text is logged or uploaded.
- `CaptureRepositoryImpl.retained` is the one place that decides whether a capture's text is stored.
  It drops the body and extras when raw-text retention is off or `NotificationIdentifiers.mentionsSecret`
  matches (one-time passwords, PINs, verification codes), for notifications and OCR text alike. The
  check is deliberately broad and English-keyed; a false match only costs troubleshooting text.
- User notification templates are local, source-package scoped, and declarative: one literal
  message pattern with one numeric amount slot and a user-selected income/expense direction.
  They are excluded from portable backups, do not run user code, match transfers, upload message
  text, or bypass review.
- Capture notifications require a separate opt-in. Confirm and Edit require a source in the
  bundled finance catalog, an eligible pending transaction, and visible amounts. Hide amounts
  limits the notification to Open review. Protected actions pass through app unlock and
  recheck the transaction before changing the ledger. Undo is scoped to the confirmation
  that produced the notification.

## Export and telemetry

- On CSV export, a cell that starts with a formula character gets a `'` prefix
  (`TransactionCsv.needsSpreadsheetEscape`, `RawCaptureCsv`). This blocks formula injection
  when the file is opened in a spreadsheet.
- Sentry (`CrashReporting.kt`) sends no PII, screenshots, view hierarchy or replays. `scrub`
  removes messages and breadcrumbs. Only the fixed "Error reported" log line is sent, and
  metrics keep only `SAFE_METRIC_ATTRIBUTES`. Each consent gates its own payloads: crash
  reporting (`transmitting`) gates error events and the bug-report form, and usage statistics
  (`usageTransmitting`) gates the log line and metrics. With both off, Sentry is closed. Bytecode tracing is disabled, sampling is zero, and the
  transaction callback drops every performance payload (KI-028).
  The explicit bug-report form sends only the user-entered description as Sentry feedback linked
  to a scrubbed event, requires crash-report consent, and attaches no ledger data or images.
- Backup/CSV disclosure and restore use `rememberSensitiveAction` for a fresh PIN verification
  after the file picker, honoring the same persistent lockout. Cancellation or unreadable PIN
  state must not disclose or replace data. CSV remains plaintext by explicit user choice.
- The monthly report PDF (`ReportPdf.android.kt`, `MonthlyReportScreen.kt`) follows the same path: confirmation dialog,
  system file picker, fresh PIN check, then the PDF is drawn in memory and written straight to the chosen URI. There is no
  share sheet, `FileProvider` or cache copy; a failed or PIN-declined save deletes the empty document the picker made. It is
  plaintext by explicit choice. The report model (`MonthlyReport`) has no field for notes, tags, source apps, capture text
  or images, so they cannot reach the file. Titles, categories and account names do appear.
- Report PDF import (`PdfText`, `ReportPdfImport`, `TransactionFiles.android.kt`) reads only Notifly's own report layout:
  a file starting `%PDF-` is held in memory (10 MB cap, Flate output capped at 40 MB), never written to disk, logged or
  echoed in messages, and anything unrecognized is refused with `PdfUnsupported`. Encrypted, object-stream and non-Flate
  PDFs are refused. Rows become `NEEDS_REVIEW` drafts through the same preview and batch undo as CSV; transfer rows are left out.
- Every PendingIntent uses `FLAG_IMMUTABLE`.
- Self-hosted sync (Settings > Self-hosted server) sends only the confirmed PHP fields in
  `SyncTransaction`, plus the names of the row's accounts (`SyncAccountNames`) when the server reports
  `syncAccountNames`. Account ids, last four digits and balances are never sent. On first pair all confirmed PHP rows are queued; a queue entry is
  acknowledged only after the server's 200, so a failure keeps it.
- Two-way sync (ADR 0017, `SyncLedger`) runs only when the server reports `TWO_WAY` for this device.
  Server rows are untrusted input: `TwoWayProtocol` refuses fractions, strings and out-of-range
  integers, `syncContentProblem` checks type, currency, text limits and dates, and a row that fails is
  kept as a reason without its content. Nothing received writes to `transactions`; only the person's
  decision does, through the ordinary save and delete paths, and it fails if either side changed
  since it was shown. A page and its cursor commit together. A cursor or revision that moves
  backward stops sync. A device that has used two-way sync never returns to the upload-only protocol
  on that pairing. After pairing or a restore, uploads wait for the person to approve a preview.
- Transport is HTTPS only; `usesCleartextTraffic=false` stays. `ServerHttp` first calls
  `GET /api/discovery` with no secret, records the presented certificate and shows its SPKI
  SHA-256 fingerprint (first 96 bits). The person compares it with `notifly pair` or the server
  dashboard before confirming. Pairing and every later request use `PinnedTrustManager`, which
  accepts only that SPKI, and pairing also checks the server id. The pin replaces hostname
  verification because LAN addresses change. A mismatch keeps the queue and prompts the person
  to check the new fingerprint. Re-trust probes without a token, requires explicit fingerprint
  confirmation, and checks the saved server ID again over the newly pinned connection before
  saving the updated pin and URL.
- The device token, pin, URL and server identity are AES-256-GCM encrypted with the Android
  Keystore key (`StorageEncryption`) in `noBackupFilesDir/server-connection.v2`, outside backups,
  and never logged. `ServerHttp` disables redirects and caps responses at 1 MiB. Restore can
  resume the same pairing only with a device-bound proof over the backup database. Otherwise
  uploads stay paused. See [the restore decision](../adr/0013-preserve-self-hosted-pairing-on-verified-restore.md).
- LAN discovery (`ServerDiscovery.kt`, `_notifly._tcp`) runs only while the dialog shows a URL
  field. mDNS is spoofable: a result only fills that field, sends no secret, and the fingerprint
  comparison and pairing code stay mandatory. The URL is built from the resolved address and port,
  never from TXT text; names are stripped of control and format characters and capped, as is the
  list. After pairing only the saved server id is offered, and that id is still checked over TLS
  (`probeReplacement`, `trustReplacement`). Names, addresses and ids are never logged.
- The server stores the data encrypted at rest (SQLCipher-compatible ChaCha20 cipher, key held by
  its owner), but the owner can read it. Sync is not end-to-end encrypted.
- The Sentry DSN is in the APK by design; it only permits submitting events. Abuse is limited
  to junk crash reports, handled with Sentry rate limits and inbound filters.

## Release signing

- Use Play App Signing. Keep the upload key offline and out of the repository; CI receives it
  only through secrets. A leaked upload key can be reset through Play; an app signing key cannot.

## CI and supply chain

- `conventions.yml` passes the PR title through `env` (`PR_TITLE`) and never interpolates it into
  `run:`, which prevents script injection. The job's token can write to pull requests. Only the label
  steps and the checkout receive it, and the checkout does not keep it; never pass it to the step that
  runs PR code. Keep it on `pull_request`: `pull_request_target` would run PR code from forks too.
- `.github/rulesets/tag-creation.json` lets only repository admins create tags, and tags
  trigger releases. `tag-immutability.json` stops tags from being moved.
- `tools/fetch_model.sh` checks the downloaded model's SHA-256 before using it.
- `security-scan.yml` runs mobsfscan on shipped source sets and fails on WARNING or ERROR, and on
  scanner errors such as timeouts. Kotlin that semgrep cannot fully parse only raises a warning.
  It runs on ready PRs and by hand (`gh workflow run security-scan.yml`), not on pushes to master, on a
  GitHub-hosted Ubuntu runner because libsast skips its code rules on native Windows.
  The job creates an isolated Python environment with the pinned scanner.
  Suppress only a reviewed false
  positive, with a `// mobsf-ignore: RULE_ID` comment on that line or a justified `.mobsf` entry.
