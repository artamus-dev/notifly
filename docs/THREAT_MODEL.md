# Threat model

What notifly protects, from whom, and where protection stops. The controls themselves, and the
code that enforces each one, are in [`agents/security.md`](agents/security.md). Update this file
when a feature adds an asset, a data flow or a trust boundary. Last reviewed for v0.12.0; no
external security review has been done yet.

## Assets

| Asset | Where it lives | Why it matters |
| --- | --- | --- |
| Notification text from allowed apps | Memory during parsing; `raw_captures.body` only if the owner opts in to keeping it | Contains account numbers, names, balances, references |
| Shared images and their OCR text | Memory only, never written | Receipts and loan statements |
| Ledger: transactions, accounts, balances, bills, debts, goals, notes | SQLCipher database | Personal financial history |
| Goal cover photos | `goal_images` table | Personal images, EXIF stripped |
| App lock PIN | PBKDF2 hash and salt in encrypted preferences | Guards the UI |
| Database and preferences keys | Wrapped by a device-bound Android Keystore key | Unlocks everything above |
| Backup files and their password | Wherever the owner saves the file; password never stored | Portable copy of the ledger |
| Release signing (upload) key | Offline, and CI secrets | Lets someone ship an "update" |
| Device token for a sync server | (Planned) app storage | Lets someone write to the owner's server |

## Actors

- **Another app on the same phone**: can send intents and share content to notifly, post
  notifications, and read anything left world-readable.
- **Someone who can message the owner**: SMS or chat text appears as a notification from the
  messaging app.
- **Someone with the locked phone**: a thief, or a person borrowing it.
- **Someone with the unlocked phone**: the owner's session is open.
- **Network observer**: on the same Wi-Fi or on the path to GitHub or Sentry.
- **Supply chain**: a compromised dependency, GitHub Action, or the remote app catalog.
- **Service operators**: GitHub (catalog, releases), Sentry (opt-in telemetry), Google Play.

Out of model: a rooted or otherwise compromised OS, malware the owner granted accessibility
access, and forensic attacks on a running, unlocked device. Android's sandbox and Keystore are
assumed to hold; if they do not, no app-level control can protect the ledger.

## Trust boundaries and data flows

```mermaid
flowchart LR
    subgraph Phone
        N[Notifications from allowed apps] -->|package allow-list| P[On-device parser]
        S[Share intent / images] -->|explicit user action| O[On-device OCR] --> P
        P --> D[(SQLCipher ledger)]
        D --> B[Encrypted backup file]
        D --> C[CSV export, plaintext by choice]
        D -->|confirmed rows, allow-listed fields| Q[Pending-change queue]
    end
    Q -.->|planned: LAN sync| Srv[(Owner's notifly-server)]
    Cat[GitHub app catalog] -->|untrusted JSON, 64 KB cap| Phone
    Phone -->|opt-in, scrubbed| Sen[Sentry]
```

Data crossing a boundary outward is limited to: the encrypted backup or CSV the owner exports,
opt-in scrubbed Sentry events, and (planned) confirmed transactions to the owner's own server.
Notification text and shared images never cross.

## Threats

Status: **Mitigated** (a control exists), **Partial** (reduced, gap documented),
**Accepted** (known and tolerated).

### Capture and input

| Threat | Status | Controls and residual risk |
| --- | --- | --- |
| A non-allowed app's notifications are read | Mitigated | Package check uses system-supplied `sbn.packageName` before any text is read. |
| Someone sends an SMS/chat message shaped like a bank alert | Accepted (KI-030) | Row lands in review and never moves the balance; owner is steered to allow only bank and e-wallet apps. |
| Replayed notification creates duplicates | Mitigated | Posting fingerprint reserved atomically with the capture; legacy receipts cover upgrades. |
| Forged share intent reads our own files or a fake provider | Mitigated | `content:` URIs only, own and unresolvable authorities rejected, byte and pixel caps, image never written. |
| A crafted share is imported without consent | Mitigated | Share queued until unlock and explicit confirmation. |
| Parsed, imported or CSV data moves the balance | Mitigated | Starts `NEEDS_REVIEW`; only own-account transfers are confirmed on save. |
| A wrong amount is invented by the parser | Mitigated / Partial | Missing amounts stay unrecognized; misreads still possible (e.g. KI-033), and review is the backstop. |
| Malicious remote app catalog | Mitigated | Bare GET, size and count caps, validation, never auto-creates anything, bad fetch keeps cache. |

### Data at rest

| Threat | Status | Controls and residual risk |
| --- | --- | --- |
| Database or preferences copied off a locked phone | Mitigated | SQLCipher and authenticated preference encryption under a device-bound Keystore key; Android backup and device transfer disabled. |
| Keys unusable while locked would stop capture | Accepted | Keys do not require user authentication, so a compromised running app process can read data. File protection, not a vault. |
| Backup file stolen | Mitigated | AES-256-GCM chunked envelope, PBKDF2-SHA256 600,000 rounds, separate password; strength depends on the password the owner picks. |
| Crafted backup file restored | Mitigated | Authenticated before opening, entry allow-list and size caps, schema checks, PIN and lock settings ignored. |
| CSV export read by others or opened in a spreadsheet | Partial | Plaintext by explicit choice behind fresh PIN check; formula injection escaped. |

### Device access and UI

| Threat | Status | Controls and residual risk |
| --- | --- | --- |
| Someone with the locked phone opens the app | Mitigated | PIN/biometric lock, re-lock on leaving the app, escalating lockouts. Changing the system clock can shorten a lockout. |
| PIN brute force | Mitigated | PBKDF2 120,000 rounds, constant-time compare, lockout up to 64 minutes. |
| Screenshots, recents thumbnails, overlays | Mitigated | `FLAG_SECURE` in release builds, obscured touches rejected; popup windows are not covered. |
| Accessibility malware reads the screen | Accepted | Out of model; API 34+ marks the UI sensitive, which limits only non-tool services. |
| Widgets leak finances on the lock screen | Mitigated | Private mode hides names, counts, dates and progress; setup needs fresh authentication. |
| Someone with the unlocked, open app | Accepted | Sensitive exports and restore ask for the PIN again; everything else is visible. |

### Network and telemetry

| Threat | Status | Controls and residual risk |
| --- | --- | --- |
| Ledger data in telemetry | Mitigated | Sentry opt-in per purpose; messages, breadcrumbs, PII, screenshots and traces dropped. Pre-v0.11.0 trace leak recorded as KI-028. |
| Network observer reads app traffic | Mitigated | Only HTTPS requests today (catalog, model download, Sentry), none with ledger data. |
| (Planned) sync traffic on the LAN is read or replayed | Open | Server defaults to HTTP; Android needs a cleartext or TLS decision. See the server's threat model and ADR 0009. |

### Supply chain and release

| Threat | Status | Controls and residual risk |
| --- | --- | --- |
| Malicious update signed with a stolen key | Mitigated | Play App Signing; upload key offline and resettable. Sideloaded APK users rely on the GitHub release. |
| Tag moved or forged to trigger a release | Mitigated | Tag creation limited to admins and tags immutable via rulesets. |
| Compromised GitHub Action or dependency | Partial | Actions pinned to commit SHAs, Dependabot, mobsfscan in CI, model download checked by SHA-256. No SBOM or dependency review gate yet. |
| Script injection in CI | Mitigated | PR titles passed through `env`, never interpolated. |

## Known gaps and next steps

1. No independent review. Before a public release: a mobile and API penetration test covering
   the app and the self-hosted sync server.
2. Sync client and its transport policy are undesigned (ADR 0009).
3. Lockout relies on wall-clock time.
4. No SBOM or provenance for release APKs.
5. Revisit this model when sync or iOS capture changes the boundaries.
