# Security model

Controls that are deliberate. Before you report one as missing or weaken one, read the code
that enforces it. Each line gives the control, where it lives, and why it exists.

## App lock

- PINs are stored as PBKDF2-HMAC-SHA256 with 120,000 rounds and a random salt. The PIN itself is
  never stored. See `PinHash.kt` (`PIN_ITERATIONS`, `pbkdf2`) and `AppPreferences.setPin`.
- PIN checks use `constantTimeEquals`. Five misses in a row lock entry for 30 s
  (`AppPreferences.verifyPin`, `MAX_PIN_FAILURES`, `PIN_LOCKOUT`). This limits brute force on a
  4–6 digit space.
- A successful biometric check still asks `lockoutSeconds()` first
  (`LockScreen.kt`, `biometricUnlock`), so biometrics can't skip an active PIN lockout.
- The app re-locks on `ON_STOP` (`NotiflyApp.kt`, `LifecycleEventEffect`). Background the app
  and it locks again.

## Backup and restore (`AppBackup.kt`)

- Export blanks `raw_captures.body` and `extras`, then runs `VACUUM INTO` so deleted pages can't
  hold raw notification text.
- `stage` accepts exactly two zip entries, `DATABASE_ENTRY` and `PREFERENCES_ENTRY`, each with a
  size cap. It rejects newer schema versions, triggers and views, and drops
  `room_master_table` so Room validates the full schema rather than trusting a matching
  identity hash. A backup file is untrusted input.
- `AppPreferences.restore` writes only the keys in the `backup*` lists. PIN, salt and lock keys
  are ignored, so a crafted backup can't set or clear the app lock.
- The manifest sets `allowBackup="false"` and uses `data_extraction_rules`, so cloud and device
  transfer can't copy the database.

## Capture

- The allow-list check uses `sbn.packageName`, which the system supplies and the sending app
  can't spoof (`NotificationCaptureService.toEvent`). Notification text is read only after the
  source accepts the package.
- Shared-image import is deliberately not allow-list gated: sharing is the user's explicit
  action. `ShareSourceRules.decide` only labels the capture's source app.
- `SharedImageReader.read` treats the URI as hostile. It accepts only `content:` URIs and
  rejects authorities that point at our own provider or resolve to no provider at all.
  `QUERY_ALL_PACKAGES` lets every real provider resolve, so a null result means a forged
  `0@<ours>` authority. The provider's `getType` decides the type, and the reader caps bytes,
  sides and decoded pixels. It never writes the image anywhere.
- Goal cover photos are the one stored image: the person picks one with the system photo picker
  (no camera or storage permission). `encodeGoalPhoto` downscales it to 720 px on the long side,
  applies EXIF rotation and re-encodes JPEG q85, which strips EXIF and location. The JPEG is stored
  in `goal_images`, included in local backups, and never synced.
- Parsed, imported and detected income and expense rows start as `NEEDS_REVIEW`
  (`TransactionCsv.decodeEntries`, `decodeBudge`, `TransactionDao`), so untrusted input can't
  move the balance. The exception is transfers between the user's own accounts:
  `TransactionDao.validated` confirms them, and that includes imported transfers.
- The app catalog (`AndroidAppCatalog.kt`) is fetched with a bare GET at most daily and carries no
  user data. The remote copy is untrusted: it is capped at 64 KB and 300 apps, must be version 1, and
  invalid packages, types or names are dropped. A catalog only suggests apps and offers accounts; nothing
  is created without the user's confirmation on the setup screen. A bad fetch never replaces the cache.
- A package's primary account (`Account.primaryApps`, `defaultFor`) catches alerts that name no account
  when several accounts are linked. A contradictory last-four still blocks the fallback
  (`matchAccount`), and a name match wins over the primary. Transfers never use the primary: only a single linked account or an explicit match resolves them.

## Export and telemetry

- On CSV export, a cell that starts with a formula character gets a `'` prefix
  (`TransactionCsv.needsSpreadsheetEscape`, `RawCaptureCsv`). This blocks formula injection
  when the file is opened in a spreadsheet.
- Sentry (`CrashReporting.kt`) sends no PII, screenshots, view hierarchy or replays. `scrub`
  removes messages and breadcrumbs. Only the fixed "Error reported" log line is sent, and
  metrics keep only `SAFE_METRIC_ATTRIBUTES`. Turning reporting off drops everything, because
  `transmitting` gates each callback. Transactions are not scrubbed; see KI-028.
  The explicit bug-report form sends only the user-entered description as Sentry feedback linked
  to a scrubbed event, requires crash-report consent, and attaches no ledger data or images.
- Every PendingIntent uses `FLAG_IMMUTABLE`.

## CI and supply chain

- `pr-labeler` passes the PR title through `env` (`PR_TITLE`) and never interpolates it into
  `run:`, which prevents script injection.
- `.github/rulesets/tag-creation.json` lets only repository admins create tags, and tags
  trigger releases. `tag-immutability.json` stops tags from being moved.
- `tools/fetch_model.sh` checks the downloaded model's SHA-256 before using it.
