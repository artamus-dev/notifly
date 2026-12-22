<h1 align="center">notifly</h1>

<p align="center">
  <b>Every ping, checked.</b><br>
  A personal finance tracker that turns your bank and e-wallet notifications into a ledger, and never counts a cent until you confirm it.
</p>

<p align="center">
  <a href="https://github.com/kryoware/notifly/actions/workflows/ci.yml"><img alt="CI" src="https://img.shields.io/github/actions/workflow/status/kryoware/notifly/ci.yml?branch=master&label=CI&logo=githubactions&logoColor=white"></a>
  <a href="https://github.com/kryoware/notifly/releases/latest"><img alt="Latest release" src="https://img.shields.io/github/v/release/kryoware/notifly?include_prereleases&sort=semver&logo=android&logoColor=white"></a>
  <a href="LICENSE"><img alt="License: AGPL-3.0" src="https://img.shields.io/github/license/kryoware/notifly"></a>
  <img alt="Android 8.0+" src="https://img.shields.io/badge/Android-8.0%2B%20(API%2026)-3DDC84?logo=android&logoColor=white">
  <img alt="Kotlin" src="https://img.shields.io/badge/Kotlin-2.4-7F52FF?logo=kotlin&logoColor=white">
  <img alt="Compose Multiplatform" src="https://img.shields.io/badge/Compose%20Multiplatform-1.13-4285F4?logo=jetpackcompose&logoColor=white">
  <img alt="On-device parsing" src="https://img.shields.io/badge/parsing-on--device-7443E6">
  <a href="https://github.com/kryoware/notifly/commits/master"><img alt="Last commit" src="https://img.shields.io/github/last-commit/kryoware/notifly"></a>
</p>

<p align="center">
  <a href="#features">Features</a> ·
  <a href="#how-it-works">How it works</a> ·
  <a href="#privacy">Privacy</a> ·
  <a href="#installation">Installation</a> ·
  <a href="#building-from-source">Building</a> ·
  <a href="#documentation">Docs</a> ·
  <a href="#contributing">Contributing</a>
</p>

> [!WARNING]
> notifly is **pre-release software** under active development. Cloud sync is not configured yet, and the app has not been published to the Play Store. Keep your own records while you try it out.

---

## Why notifly?

You already get a notification for every GCash send, Maya top-up and bank transfer. notifly reads those pings **on your phone** and turns each one into a draft transaction. You glance, confirm, and your balance is up to date. You don't have to type anything.

- **No typing.** The ledger builds itself from notifications you already get, or from a screenshot you share.
- **You confirm everything.** Captured income and expenses start as *Needs review*. They never change your headline balance until you confirm them.
- **Private by design.** Notification text and shared images are read on-device and never leave the phone.
- **Works offline.** No account, no sign-up, no server needed. Manual entry works even without notification access.

## Features

| Name | How it works |
|---|---|
| **Automatic capture** | Reads notifications only from apps you allow-list. On-device rules find the amount and direction; release builds add a bundled [on-device classifier](docs/CLASSIFIER_MODEL.md). |
| **Guided app setup** | A curated catalog spots finance apps you have installed (GCash, Maya, BPI, BDO, UnionBank, Shopee, Lazada, Grab) and offers matching accounts. Nothing is created until you confirm. |
| **Screenshot import** | Share a screenshot or receipt to notifly. Its text is read on-device and becomes a draft. Loan statements open *Review loan* to save as a debt instead. See [share import](docs/SHARE_IMAGE_IMPORT.md) and [loan import](docs/LOAN_IMAGE_IMPORT.md). |
| **Review queue** | Drafts wait in *Needs review*, shown as a separate pending line that never mixes with the confirmed balance. |
| **Full ledger** | Add, edit, search (with history) and combine filters. Bulk actions with long-press selection and swipe actions. |
| **Accounts & transfers** | Per-account balances, pinned accounts at the top of lists and pickers, transfer detection that keeps transfers out of spending, and transfer fees. |
| **Budgets & bills** | Monthly, category and group budgets, sub-categories, and a Bills tab with reminders parsed from notifications. |
| **Debts** | Loans, installments and IOUs, both what you owe and what you're owed. Only linked, confirmed transactions pay them down. |
| **Savings goals** | Targets with a deadline or a regular set-aside amount. Record set-asides and withdrawals, get payday reminders, and add a cover photo. Progress is what you set aside, never an account balance. |
| **Missions & notes** | Daily, weekly and monthly missions you tick off by hand, or that complete from confirmed expenses and linked transfers. Notes stay on the device. |
| **Stats** | Income-to-spending flow, category breakdowns and spending trends. View a pay period or custom range, or look back with a year in review. |
| **Notifications** | Opt-in review reminders, goal reminders, capture alerts, budget alerts and weekly summaries, alongside bill, debt and card reminders. See [`docs/NOTIFICATIONS.md`](docs/NOTIFICATIONS.md). |
| **Home screen widgets** | Today's captures, bills due soon, remaining budget, one or all savings goals, and missions. |
| **App icon shortcuts** | On Android, press and hold the app icon to add a transaction or open your review queue. |
| **Notification log** | See every captured notification, how it was parsed, or why it wasn't recognized. Clear it whenever you want. |
| **CSV import / export** | Move your ledger in and out as plain CSV; Budge exports and Notifly monthly report PDFs import too. Imported income and expenses go to review first. See [`docs/TRANSACTION_CSV.md`](docs/TRANSACTION_CSV.md). |
| **Monthly report** | Preview a month and save a designed PDF with totals, transfers, categories and transactions. See [`docs/MONTHLY_REPORT.md`](docs/MONTHLY_REPORT.md). |
| **Backup & restore** | Save a backup file from Settings > Your data and restore it later, or turn on weekly backups to a folder you choose. |
| **App lock** | Protect the app with a PIN or biometrics. It locks again whenever you leave it. |
| **Look & feel** | Four palettes plus your wallpaper colors, in light, dark or system mode, with live previews and themed launcher icons. |
| **Demo mode** | Explore the app with sample data, kept apart from your ledger. |
| **Adaptive layouts** | Phone, tablet and foldable layouts. |
| **Accessible** | State is never shown by color alone, swipe actions have accessibility alternatives, and the app follows system font scale and reduced motion settings. |

## How it works

```mermaid
flowchart LR
    A[Bank / e-wallet<br>notification] --> B{Allow-listed<br>app?}
    B -- no --> X[Dropped<br>nothing stored]
    B -- yes --> C[On-device parser<br>+ classifier]
    S[Shared screenshot<br>or receipt] --> O[On-device OCR] --> C
    C -- no amount --> U[Unrecognized<br>no transaction]
    C -- amount found --> D[Draft<br>NEEDS_REVIEW]
    D -- you confirm --> E[Confirmed<br>moves balance]
```

1. **Grant notification access.** Android treats this as *special access*, so you turn it on in system settings instead of answering a permission dialog. notifly takes you there and shows whether the listener is actually connected.
2. **Pick your apps.** notifly suggests the finance apps it recognizes and only reads notification text from apps you allow-list.
3. **Review and confirm.** Each captured payment shows up as a draft. Confirm it, edit it, or delete it.

Replaying the same notification posting creates no duplicate. Identical text in a later posting can create a new draft; the [capture identity rules](docs/agents/security.md#capture) explain upgrade compatibility. If notifly can't find an amount, it doesn't create a transaction. It never guesses one. Transfers between your own accounts are the one exception to review: they move money between your accounts, so they're confirmed when saved.

## Privacy

Privacy is part of the architecture. You can't switch it off in settings.

- Notification text is parsed **on-device** and is **never** sent over the network or written to logs.
- Text from apps that aren't allow-listed is never read, and nothing about those notifications is stored.
- Shared images are read on-device, held in memory only and never saved.
- Keeping raw notification text is **off** by default. If you turn it on, the text stays on the device for troubleshooting only, and text that mentions a one-time password, PIN or verification code is not kept.
- Outside opt-in Sentry and an optional self-hosted server you pair yourself, notifly makes two network requests, and neither carries app data: a daily fetch of the app catalog from GitHub, and a one-time download of the accurate text recognition model, only if you turn it on. A paired server receives only confirmed transaction fields, and with two-way sync returns those of your other approved devices for you to review.
- Sentry has two separate settings, both **off** by default. *Send crash reports* sends stack traces without exception messages or breadcrumbs. *Send usage statistics* sends counts. *Report a bug* sends your description with basic app and device diagnostics, and needs crash reports on. Performance tracing is disabled; before v0.11.0, builds sent unscrubbed traces to opted-in users ([KI-028](KNOWN_ISSUES.md)).
- The Android database, app preferences and saved budget-widget settings are encrypted with device-bound keys.
- Android backup and device transfer are disabled. A manual backup file (Settings > Your data) holds your accounts, transactions, bills, debts, savings goals with their photos, and settings, but no notification text and no app PIN. It uses a separate password and authenticated encryption. Notifly reads each saved file back before counting it as a backup, and Settings shows how long ago that was.
- Weekly backups are **off** by default. They write the same kind of file to a folder you choose and keep the newest three. Notifly then stores the backup password on the device, encrypted with a device-bound key, and erases it when you turn them off. Google Drive does not offer its folders to other apps, so choose phone storage, a memory card, a USB drive or a storage app that does ([decision](docs/adr/0019-scheduled-backups-keep-a-wrapped-password.md)).
- To restore on a new installation, choose **Restore from backup**, pick the file and enter its password. Notifly shows what the file holds beside what is on the device before anything is replaced; canceling there changes nothing. The password cannot be recovered, so a backup without it cannot be restored. A device paired with a self-hosted server must be paired again after a restore ([KI-043](KNOWN_ISSUES.md)).

Read the [privacy policy](https://notifly.bsumatra.dev/privacy) (source: [`docs/PRIVACY.md`](docs/PRIVACY.md)) and the [security controls](docs/agents/security.md).

## Installation

notifly is not on the Play Store yet.

- **Releases:** each [GitHub Release](https://github.com/kryoware/notifly/releases) attaches a signed APK (`notifly-vX.Y.Z.apk`) and an AAB.
- **From source:** build and install a debug APK yourself (see below).

**Requirements:** Android 8.0 (API 26) or newer.

When switching source builds or worktrees on one installation, follow the
[database compatibility procedure](docs/agents/workflow.md#database-worktrees).

> [!NOTE]
> iOS isn't supported, and that won't change with more work: iOS has no API for reading other apps' notifications. The iOS targets exist only to keep the shared code platform-neutral.

## Building from source

**Prerequisites**

- JDK 17
- Android SDK (compile SDK 37)
- Python 3 for the repository checks
- Android Studio (latest stable or newer), or just the command line

```bash
git clone https://github.com/kryoware/notifly.git
cd notifly

# Unit tests (includes the parser regression suite) and a debug APK
./gradlew :shared:testDebugUnitTest :app:testDebugUnitTest :app:assembleDebug

# Install the debug build (ph.notifly.android.debug) on a connected device
./gradlew :app:installDebug
```

On Windows PowerShell, use `.\gradlew.bat`. `allTests` also runs the iOS targets and needs macOS.

> [!NOTE]
> The classifier model isn't in this repository. Source builds parse with on-device rules alone and skip the three model-dependent tests. Release builds fail without the model, which [`tools/fetch_model.sh`](tools/fetch_model.sh) downloads from a private repository. See [`docs/CLASSIFIER_MODEL.md`](docs/CLASSIFIER_MODEL.md).

Useful tasks:

| Task | What it does |
|---|---|
| `./gradlew :app:lintDebug :shared:lintDebug` | Android lint, as CI runs it |
| `python tools/check_money.py` | Money guard: rejects lossy money conversions and animations |
| `python -m unittest discover -s tools -p 'test_*.py'` | Tests for the repository tools |
| `python tools/android_device_claim.py boot` | Reserves and boots an available agent AVD; set `NOTIFLY_DEVICE_SESSION` to the handoff UUID first |
| `python tools/run_android_checks.py --serial SERIAL` | Instrumented UI suite on a [claimed emulator](docs/agents/workflow.md#device-verification-and-evidence), with `NOTIFLY_DEVICE_SESSION` set |
| `./gradlew :app:assembleDebug` | Debug APK at `app/build/outputs/apk/debug/` |
| `./gradlew :app:bundleRelease` | Release AAB; needs the classifier model, and is unsigned without signing variables (see below) |

<details markdown="1">
<summary><b>Release signing</b></summary>

Release builds read each value from a Gradle property (for example in `~/.gradle/gradle.properties`) or, failing that, an environment variable:

| Gradle property | Environment variable | Purpose |
|---|---|---|
| `notiflyKeystoreFile` | `KEYSTORE_FILE` | Path to the keystore |
| `notiflyKeystorePassword` | `KEYSTORE_PASSWORD` | Keystore password |
| `notiflyKeyAlias` | `KEY_ALIAS` | Signing key alias |
| `notiflyKeyPassword` | `KEY_PASSWORD` | Signing key password |
| `sentryDsn` | `SENTRY_DSN` | Optional crash reporting |
| | `SENTRY_AUTH_TOKEN`, `SENTRY_ORG`, `SENTRY_PROJECT` | Optional mapping upload and CI release registration |

If the signing variables aren't set, the local release build is unsigned. Pushing a `v*.*.*` tag runs [`release.yml`](.github/workflows/release.yml), which fetches the classifier model with the `NOTIFLY_MODEL_TOKEN` secret, builds a signed AAB and APK, and creates a draft GitHub Release. Only repository admins can create tags, and the `.githooks` pre-push hook rejects tags that aren't SemVer.

Displayed versions and Android update ordering are separate. Follow
[release numbering](docs/PLAY_STORE.md#release-numbering) for CI codes, local builds
and reruns.

With `SENTRY_AUTH_TOKEN` configured, the workflow also registers and finalizes a
Sentry release with commits from the checkout. The token needs release write
permission (`project:releases`); `SENTRY_ORG` and `SENTRY_PROJECT` default to
`kryoware` and `fundflow-android`, matching the Gradle mapping upload. The release
ID comes from the APK metadata (`applicationId@versionName+versionCode`), matching
the Android SDK's default. Events use `production` for release builds and `debug`
for debug builds, and are sent only when the user turns on the matching setting.
Automatic session tracking is off, so release health has no session data.
Creating a draft does not record a production deployment. See
[Sentry Releases](https://docs.sentry.io/product/releases/) for dashboard usage.

Tagged builds use the tag as their displayed version. Other source builds read
[`VERSION`](VERSION). When you publish the draft, [`release-metadata.yml`](.github/workflows/release-metadata.yml) commits the newest
published version and [`CHANGELOG.md`](CHANGELOG.md) to `master`, so pulling
`master` also updates the version shown in Settings. Release notes opens the
GitHub release for that version. With protected `master`, configure the
`RELEASE_METADATA_TOKEN` Actions secret with a token that has Contents write
permission and can bypass the required PR review (for example, a repository
admin token when admin enforcement is disabled). Otherwise the workflow uses
`GITHUB_TOKEN`, which requires branch rules to allow the Actions bot to push.
Commits made with `GITHUB_TOKEN` do not trigger another CI run.
</details>

## Tech stack

| Layer | Technology |
|---|---|
| Language | Kotlin Multiplatform |
| UI | Compose Multiplatform, Material 3 (adaptive navigation) |
| Widgets | Jetpack Glance |
| Storage | Room (SQLCipher on Android), DataStore |
| DI | Koin |
| Async | Coroutines, kotlinx-datetime |
| OCR | Tesseract4Android |
| Charts | Koala Plot, Drafter (flow chart) |
| Crash reporting | Sentry (opt-in) |
| Licenses screen | AboutLibraries |
| Testing | kotlin.test, Robolectric, Compose UI tests on an emulator |

### Project layout

```
app/      Android entry point, NotificationCaptureService, home screen widgets
shared/   commonMain     domain, data (parsers, CSV), ui (Compose), di
          androidMain    notification and shared-image sources, OCR, classifier, app catalog, backup, DB builder
          iosMain        unavailable capture source, DB builder
          commonTest     parser regression suite and domain tests
          androidUnitTest, androidInstrumentedTest   Robolectric and emulator UI tests
docs/     design, privacy, feature notes, adr/ (sync decisions), agents/ (contributor workflow)
tools/    money guard, Android check runner, palette and icon generators, release metadata, sync prototype
```

The code is layered **Data → Domain → Presentation**. The domain layer is pure Kotlin with no platform imports; repository interfaces live there and their implementations live in data. Notification capture goes through the `TransactionSource` interface, and shared images go through `SharedImageSource`.

## Documentation

| Doc | Contents |
|---|---|
| [`PRODUCT.md`](PRODUCT.md) · [`GLOSSARY.md`](GLOSSARY.md) | Product purpose, principles and domain terms |
| [`DESIGN.md`](DESIGN.md) | Design system: color, type, components |
| [`docs/NOTIFICATIONS.md`](docs/NOTIFICATIONS.md) | Reminder and alert types |
| [`docs/SHARE_IMAGE_IMPORT.md`](docs/SHARE_IMAGE_IMPORT.md) · [`docs/LOAN_IMAGE_IMPORT.md`](docs/LOAN_IMAGE_IMPORT.md) | Screenshot and loan statement import |
| [`docs/CLASSIFIER_MODEL.md`](docs/CLASSIFIER_MODEL.md) | The bundled on-device notification classifier |
| [`docs/RECORDING_GUIDE.md`](docs/RECORDING_GUIDE.md) | Expense vs transfer, credit cards, installments, bills and debts |
| [`docs/TRANSACTION_CSV.md`](docs/TRANSACTION_CSV.md) | CSV import/export format |
| [`docs/MONTHLY_REPORT.md`](docs/MONTHLY_REPORT.md) | Monthly PDF report contents and semantics |
| [`docs/ACCOUNT_LOGOS.md`](docs/ACCOUNT_LOGOS.md) | Bank and card artwork decisions |
| [`docs/PRIVACY.md`](docs/PRIVACY.md) · [`docs/PLAY_STORE.md`](docs/PLAY_STORE.md) | Privacy policy source and Play Store submission notes |
| [`docs/adr/`](docs/adr/) | Architecture decisions, mostly for encrypted sync |
| [`docs/MD_ICONS.md`](docs/MD_ICONS.md) · [`docs/MD3_LIST.md`](docs/MD3_LIST.md) | Icon and list UI guides |
| [`KNOWN_ISSUES.md`](KNOWN_ISSUES.md) · [`CHANGELOG.md`](CHANGELOG.md) | Open and accepted issues; release history |
| [`AGENTS.md`](AGENTS.md) · [`docs/agents/`](docs/agents/) | Project rules and contributor workflow |

## Roadmap

- [ ] Opt-in, end-to-end encrypted sync of confirmed transactions across your own devices ([ADRs](docs/adr/), [prototype](tools/sync-prototype/))
- [ ] Play Store release
- [ ] More bank and e-wallet coverage, tuned on real samples
- [ ] iOS story: bank aggregator, file import, or manual only (undecided)

## Contributing

Contributions are welcome, especially **parser samples** for banks and e-wallets that notifly doesn't read well yet.

Before you open a PR:

1. Run the checks CI runs and make sure they pass:
   ```bash
   python tools/check_money.py
   python -m unittest discover -s tools -p 'test_*.py'
   ./gradlew :shared:testDebugUnitTest :app:testDebugUnitTest :app:assembleDebug
   ./gradlew :app:lintDebug :shared:lintDebug
   ```
2. Follow the project rules in [`AGENTS.md`](AGENTS.md). The ones that matter most:
   - Money is `Long` minor units (centavos). Never `Double` or `Float`.
   - Never log notification content or shared images, not even at debug level.
   - Parsed income and expenses start as `NEEDS_REVIEW`; only transfers between the user's own accounts are confirmed on capture. A missing amount stays unrecognized.
   - Color comes from `MaterialTheme.colorScheme` or `MaterialTheme.accents`. Literal color values belong only in `ui/theme/Color.kt`.
3. Check [`KNOWN_ISSUES.md`](KNOWN_ISSUES.md) before reporting a bug, and fill in the [pull request template](.github/pull_request_template.md) with a conventional commit title.
4. **Never paste real notification text or screenshots into issues or PRs.** Redact names, account numbers and reference numbers first.

## License

notifly is licensed under the [GNU Affero General Public License v3.0](LICENSE).
