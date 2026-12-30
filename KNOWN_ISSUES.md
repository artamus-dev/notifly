# Known Issues

Bugs and limitations known during development that are not fixed yet, or are
accepted by design. Each entry says what breaks, who is affected, and how to
work around it.

- Shipped fixes belong in [`CHANGELOG.md`](CHANGELOG.md) (generated from GitHub
  Releases). When an issue is fixed, move it to **Resolved** with the version.
- Report unverified work (device, Figma, store) in the PR validation notes.
  Release gates live in [`docs/PLAY_STORE.md`](docs/PLAY_STORE.md).
- Code-level shortcuts are marked with `ponytail:` comments. Add an entry here
  only when the shortcut is visible to users.

**Privacy:** Never paste real notification text, amounts, account numbers or
screenshots of real data into an entry. Describe the shape (e.g. "GCash
cash-in with a reference number") or use `[TEST]` samples.

## Format

IDs are `KI-NNN`, assigned in order and never reused. Sections run Open, Resolved, then Accepted last.

| Field | Values |
|---|---|
| Status | `Open` · `Investigating` · `Workaround` · `Accepted` (by design, will not fix) · `Fixed in vX.Y.Z` |
| Severity | `Critical` (data loss, privacy breach, crash on launch) · `High` (core flow broken, no workaround) · `Medium` (broken with workaround) · `Low` (cosmetic, edge case) |
| Area | `capture` · `parser` · `ledger` · `sync` · `ui` · `security` · `build` · `platform` |

```markdown
### KI-NNN: One-line summary of the user-visible problem

- **Status:** Open
- **Severity:** Medium
- **Area:** parser
- **Affects:** v0.3.0+, Android 13+ (versions, devices, OS levels)
- **Found:** YYYY-MM-DD
- **Tracking:** #123 (issue or PR link, or "none")

**Symptoms:** What the user sees, and how to reproduce it.

**Cause:** Root cause, if known. Link the code (`path/File.kt:42`).

**Workaround:** What users or developers can do meanwhile, or "None".
```

## Open

### KI-048: Some deleted receipts cannot be shared again

- **Status:** Open
- **Severity:** Low
- **Area:** capture
- **Affects:** All versions with shared image import
- **Found:** 2026-12-25
- **Tracking:** #311

**Symptoms:** Sharing a receipt again after deleting its draft or transaction says "That image was already imported." This happens when its activity log entry was cleared or has expired, when it had been merged with the other side of a transfer, or when it was deleted before updating to the version that fixed re-sharing.

**Cause:** The hash that blocks repeats outlives the log entry, and a merged transfer keeps only one side's capture ID. Older versions did not record which side a merge dropped, so the 51 to 52 migration treats every unused receipt from before it as possibly merged. In these cases nothing shows whether the receipt is still in use, so `RawCaptureDao.releaseUnusedReceipt` keeps it blocked rather than risk a duplicate.

**Workaround:** Add the transaction by hand.

### KI-045: Most screens stay in English when the app language is Filipino

- **Status:** Open
- **Severity:** Low
- **Area:** ui
- **Affects:** Unreleased; Filipino app or system language
- **Found:** 2026-12-21
- **Tracking:** #221

**Symptoms:** With Filipino selected, first-run onboarding steps 1–3, the setup guide, review queues, bill pay sheet, purchase refund actions, bug report, home-screen widgets and most Android notifications are in Filipino, but every other screen (including the onboarding app picker and widget setup) shows English. The weekly summary, budget and review notifications, and budget period and mission progress lines in widgets, are still English because they share text with those screens. Copy in translated screens quotes English labels from those screens (for example "Back up all data").

**Cause:** Strings are extracted flow by flow; only the first flows have resources (`docs/LOCALIZATION.md`).

**Workaround:** None needed; untranslated text falls back to English.

### KI-041: Only PHP transactions sync to the self-hosted server

- **Status:** Open
- **Severity:** Low
- **Area:** sync
- **Affects:** Self-hosted server sync (unreleased), transactions on accounts in other currencies
- **Found:** 2026-11-07
- **Tracking:** #291

**Symptoms:** Confirmed transactions in a currency other than PHP never reach the server.

**Cause:** First pair queues only confirmed `PHP` rows, and a row that is no longer a confirmed PHP transaction is sent as a delete (`AndroidServerSync.kt`).

**Plan:** [ADR 0016](docs/adr/0016-native-currency-accounts-without-implicit-conversion.md) specifies the server contract and backfill required before the gate lifts.

**Workaround:** None.

## Resolved

### KI-047: Leaving an open bill, budget, pay schedule or settings editor by tab drops its draft

- **Status:** Resolved in development
- **Severity:** Medium
- **Area:** ui
- **Affects:** Bill and Settings side panes on wide windows; the Budgets and Pay schedule screens on every width
- **Found:** 2026-12-23
- **Tracking:** none

**Symptoms:** Edit a bill in the side pane, or a budget or pay schedule, then tap a bottom tab. The unsaved fields are lost without a prompt. Identified by source review; not reproduced on a device.

**Cause:** Only the transaction editor reports unsaved edits (`EditorState.dirty`). The other editors keep drafts but cannot say whether they differ from the stored values, so `AppNavigation.tab` cannot ask.

**Workaround:** Save before choosing another tab.

**Resolution:** The bill side pane, Budgets, Pay schedule and the Report a bug form report unsaved edits to the same discard prompt as the transaction editor. Tab taps, choosing another bill and switching the Settings pane ask first; discarding also drops the draft. The editor's own save, delete and replace never ask. Back behaves as before.

### KI-037: The server URL must be typed; there is no mDNS discovery

- **Status:** Resolved in development
- **Severity:** Low
- **Area:** sync
- **Affects:** Self-hosted server sync (unreleased), Settings > Self-hosted server
- **Found:** 2026-11-07
- **Tracking:** #292

**Symptoms:** The app does not find servers on the network. The person enters the HTTPS URL by hand.

**Cause:** Discovery is not implemented in the app. LAN IPs can change, so the URL may need updating.

**Workaround:** Type the server's `https://host:port` address as the server shows it.

**Resolution:** While a server URL field is open, the app lists servers that advertise `_notifly._tcp` on the local network (`ServerDiscovery.kt`). Tapping one fills the URL; the fingerprint comparison and pairing code are still required. After pairing, only the saved server is offered, so a changed address can be found again. Typing the URL still works on networks without multicast. Not verified against a real server on a LAN.

### KI-044: Split purchase lines are counted separately by a later count-based mission

- **Status:** Resolved in development
- **Severity:** Low
- **Area:** ledger
- **Affects:** Unreleased; purchases split into several lines
- **Found:** 2026-12-19
- **Tracking:** #208

**Symptoms:** A count-based mission created after a purchase was split counts each line as a purchase. A purchase that already counts toward a count-based mission cannot be split, and a split purchase cannot be tagged to a mission.

**Cause:** The split editor checks count-based missions when it saves; mission progress counts rows and does not know which rows form one purchase (`todoProgress`).

**Workaround:** Merge the lines back into one with Edit split before creating the mission. CSV export also lists each line as its own row.

**Resolution:** Count-based missions count a split purchase once, apply the minimum to the sum of its matching lines, and exclude or restore it as a whole. Splitting is allowed for purchases that count toward or are tagged to a mission, and tagging or untagging any line applies to every line. Spending totals are unchanged.

### KI-046: Leaving Transactions on a wide screen drops an unsaved side-pane form

- **Status:** Resolved in development
- **Severity:** Medium
- **Area:** ui
- **Affects:** Tablets, unfolded foldables and other windows wide enough for the Transactions side pane
- **Found:** 2026-12-22
- **Tracking:** none

**Symptoms:** Start or edit a transaction in the side pane, then open Review from the app icon or a widget, or choose another tab. The unsaved fields are lost without a prompt. The same loss happens on any screen when Review was opened over a form and a bottom tab is chosen instead of Back. Identified by source review; not reproduced on a device.

**Cause:** Tab and list navigation pops the entry that owns the form (`AppNavigation.navigate`). The selected pane is one slot shared by every Transactions entry (`transactionPane`), so a second list can't be stacked over it.

**Workaround:** Save the transaction first, or use Back to return to a covered form.

**Resolution:** Tab taps, shortcut and widget launches, and list row or Add taps ask to discard before dropping a dirty side pane, and a tab tap asks before dropping a form covered by another screen. Confirming or deleting another row keeps the unsaved pane open. Saving, deleting or splitting in the pane never asks. Back still returns to a covered form.

### KI-042: Self-hosted sync does not download server-side entries

- **Status:** Resolved in development (issue #224)
- **Severity:** Low
- **Area:** sync
- **Affects:** Self-hosted server sync (unreleased)
- **Found:** 2026-11-07
- **Tracking:** #224

**Symptoms:** Entries that exist only on the server never appear in the app. Sync is upload-only.

**Cause:** The app only uploaded its `pending_changes` queue (`AndroidServerSync.kt`).

**Fix:** On a server with an administrator and an approved device, sync downloads first and then uploads against the revision both sides last agreed on ([ADR 0017](docs/adr/0017-bidirectional-self-hosted-sync-contract.md), `SyncLedger.kt`). New transactions, changes and deletions from other devices wait under Synced changes. Other servers stay upload-only, and the app says why. The server keeps deletion records indefinitely; purge and stale-device controls are not built.

### KI-031: Preference changes made in demo mode apply to your own app

- **Status:** Resolved in development (issue #216)
- **Severity:** Low
- **Area:** ui
- **Affects:** Demo mode, including the setup guide's "Look around with sample data" tour
- **Found:** 2026-10-22
- **Tracking:** #216

**Symptoms:** In demo mode, sample accounts, bills, debts, goals and transactions are discarded when the demo ends, but a palette, theme, PIN, pay schedule or reminder chosen during the demo stays set afterwards. When budgets follow pay periods, a pay schedule edited during the demo keeps your own budgets on the new schedule without freezing their carry-over; only the discarded demo budgets are frozen.

**Cause:** Demo mode swaps only the ledger repositories; `AppPreferences` was shared (`shared/src/commonMain/kotlin/ph/notifly/ui/NotiflyApp.kt`, `NotiflyApp` KDoc).

**Resolution:** Demo mode now uses an isolated in-memory `AppPreferences` (`AppPreferences.inMemory`) seeded with the current appearance, while lock, onboarding, and setup-guide state remain backed by real preferences. Security, telemetry, accurate OCR download/deletion, test reminders, and onboarding replay are disabled in demo mode.

### KI-043: Restoring a backup disconnects the self-hosted server

- **Status:** Resolved in development (0.15.0, issue #203)
- **Severity:** Medium
- **Area:** sync
- **Affects:** Self-hosted server sync (unreleased) after Settings backup restore
- **Found:** 2026-11-07
- **Tracking:** #203

**Symptoms:** After a restore the server shows "Not paired"; pairing again registers a new device. On a managed server the old primary device cannot be revoked, so the new device stays secondary and cannot upload.

**Cause:** A restored database rolls back the change-id sequence the server relies on, so `AppBackup.replace` deletes the sync credential (`AndroidServerSync.forgetCredential`). The old device's rows stay on the server.

**Workaround:** Pair again; the restore preview warns before anything is replaced. On a managed server, the shared ledger keeps the old primary's data until the server supports reassigning the primary.

**Resolution:** Backups verified for the current pairing restore with fresh upload change IDs above the live sequence. Other backups restore locally with uploads paused.

### KI-040: Long titles or categories stay queued and never reach the server

- **Status:** Resolved in development (0.15.0, issue #203)
- **Severity:** Low
- **Area:** sync
- **Affects:** Self-hosted server sync (unreleased), titles over 1000 characters or categories over 200
- **Found:** 2026-11-07
- **Tracking:** #203

**Symptoms:** Sync reports that some transactions exceed server limits and stay queued. Other changes still upload.

**Cause:** The server rejects these lengths (and amounts above 2^53 − 1), so `AndroidServerSync.sync` skips those entries without acknowledging them.

**Workaround:** Shorten the title or category, then sync again.

**Resolution:** Self-hosted server settings show the rejected row and the server limit, with a link to the transaction editor. Other rows can upload.

### KI-039: A changed server certificate needs disconnect and pair again

- **Status:** Resolved in development (0.15.0, issue #203)
- **Severity:** Medium
- **Area:** sync
- **Affects:** Self-hosted server sync (unreleased), after the server's certificate or key is replaced
- **Found:** 2026-11-07
- **Tracking:** #203

**Symptoms:** Sync fails with a certificate mismatch and stays failed.

**Cause:** The app pins the server certificate's SPKI fingerprint confirmed at pairing (`PinnedTrustManager` in `ServerHttp.kt`); there is no re-trust flow.

**Workaround:** In Settings, disconnect from the server, then pair again and confirm the new fingerprint. Check it against the server's own display first.

**Resolution:** The user can confirm a new fingerprint and update the URL for the same server without replacing the device identity.

### KI-038: Self-hosted sync runs only while the app process is alive

- **Status:** Resolved in development (0.15.0, issue #203)
- **Severity:** Medium
- **Area:** sync
- **Affects:** Self-hosted server sync (unreleased)
- **Found:** 2026-11-07
- **Tracking:** #203

**Symptoms:** Changes made while the app is closed or killed do not reach the server until the app is opened again.

**Cause:** `AndroidServerSync` uploads on queue changes and every 30 s in-process. No `JobScheduler` or WorkManager job exists yet.

**Workaround:** Open the app to flush the queue.

**Resolution:** Android schedules persisted network-constrained uploads with retry backoff. Sync now still sends through the same queue.

### KI-036: Automatic mission matches cannot be excluded individually

- **Status:** Resolved in development (0.15.0, issue #198)
- **Severity:** Low
- **Area:** ledger
- **Affects:** missions (unreleased), count and amount targets with automatic expense matching
- **Found:** 2026-11-06
- **Tracking:** #198

**Symptoms:** Removing an expense's explicit Mission tag does not remove it from a count or amount target when it still matches that mission's account, category, date and minimum. An expense linked to another mission can also match automatically.

**Cause:** `todoProgress` (`shared/src/commonMain/kotlin/ph/notifly/domain/model/Planner.kt`) evaluates automatic expense matching independently of explicit links. There is no stored per-mission exclusion.

**Workaround:** For a payment checklist, use Tick off with explicit transaction links. Count and amount targets can narrow their automatic filters, but cannot exclude one otherwise matching expense. Transfers only count through explicit links, so unlinking a transfer removes its contribution.

**Resolution:** Mission details can exclude an automatic match and restore it. The saved choice affects only that transaction and mission.

### KI-034: Spending missions count gross purchases, not refunds

- **Status:** Resolved in development (0.15.0, issue #198)
- **Severity:** Low
- **Area:** ledger
- **Affects:** missions (unreleased), tracking missions of type Count transactions or Amount total
- **Found:** 2026-11-03
- **Tracking:** #198

**Symptoms:** A `[TEST] ₱15,000 on groceries` mission reaches its total after ₱15,000 of confirmed grocery expenses even if a ₱2,000 grocery refund was recorded as income later in the month.

**Cause:** `todoProgress` (`shared/src/commonMain/kotlin/ph/notifly/domain/model/Planner.kt`) counts confirmed expenses and explicitly linked transfers. Income never counts, so refunds do not subtract from progress. Card payments count only when explicitly linked; their separate fees are excluded.

**Workaround:** Edit the mission's total, or delete the refunded expense instead of recording the refund separately.

**Resolution:** Confirmed linked refunds and shared-expense IOUs revise the net personal cost of the original purchase. Spending missions recalculate their total and minimum from that amount.

### KI-015: Debt payments on the Bills tab skip the calendar, summary and Paid history

- **Status:** Fixed in v0.16.0
- **Severity:** Low
- **Area:** ui
- **Affects:** Bills tab, installment debts you owe
- **Found:** 2026-10-10
- **Tracking:** #195

_Renumbered from KI-009, which was also used by the search-title entry._

**Symptoms:** The Bills tab lists each installment debt's next payment under
"Debt payments", but the Calendar tab, the "Due in the next 30 days" total and
the Paid history leave debts out. Open-balance debts have no schedule, so they
neither appear there nor get a per-payment cost estimate in the debt editor.

**Cause:** Debt payments are read live from the debt rather than stored as bills,
so progress and reminders stay in one place (`BillsModel.debtDues`).

**Workaround:** Open the Debts tab for the full schedule and payment history.

**Fix:** Bills, debt installments and card dues come from one list of due payments, so the Upcoming list, the calendar (with each installment paid or unpaid), the 30-day total, the widget and Home agree (`duePayments`, `dueCalendar` in `shared/src/commonMain/kotlin/ph/notifly/domain/model/DuePayment.kt`). Open-balance debts still have no schedule and stay on the Debts tab (#195).

### KI-010: A bill made by hand for a loan shows beside the debt's own payment

- **Status:** Fixed in v0.16.0
- **Severity:** Low
- **Area:** ledger
- **Affects:** Users who created a bill for an installment debt before debts could appear on the Bills tab
- **Found:** 2026-10-10
- **Tracking:** #195

**Symptoms:** The loan is listed twice on the Bills tab and sends two due
reminders. Paying the bill does not mark the debt's installment paid.

**Cause:** Bills and debts are separate records with no link between them. Only a
transaction linked to the debt counts toward it.

**Workaround:** Delete the hand-made bill, or link its payment transaction to the
debt with "Link existing" on the debt page.

**Fix:** The bill's page offers **Replace with debt**. Its recorded payments are linked to the debt, and the bill is hidden, so it stops showing and reminding. Later due notices with the same app and name are ignored, so the loan never comes back as a bill to review (`BillDao.recordDetected`). The Add bill form points loans to Add debt (#195).

### KI-033: A misread loan amount can survive when no printed total covers it

- **Status:** Fixed in v0.16.0
- **Severity:** Medium
- **Area:** parser
- **Affects:** v0.11.2+, shared loan screenshots (SLoan, GLoan and similar layouts)
- **Found:** 2026-10-22
- **Tracking:** #196

**Symptoms:** In **Review loan**, a fee or installment amount can be wrong. For example, `₱0.00` reads as `10.00`, or a partial-schedule row `₱414.00` reads as `1414.00`, which is still below the whole loan. The value shows as read, not as missing. Paid rows still create `NEEDS_REVIEW` drafts that need account and date confirmation.

**Cause:** Tesseract's `eng` model has no `₱` glyph, so it can read the sign as a leading `1`. `LoanParser.parse` (`shared/src/commonMain/kotlin/ph/notifly/data/parser/LoanParser.kt`) catches this only where a printed total covers the amount: a complete schedule, the GLoan charge breakdown, Amount Paid, and an installment above the whole loan. It cannot verify fees when the schedule matches without them. With a partial schedule, it cannot verify rows below the bound, or the principal and interest. It cannot verify screens that print no total.

**Workaround:** Check every amount against the screenshot before choosing **Save debt** or confirming a paid-payment draft.

**Fix:** `LoanParser` now marks an amount verified only when a printed total equals its printed parts, and reports each contradictory total with the values as read. In **Review loan**, every pre-filled amount no printed total confirmed reads "Not checked against a printed total" and has a **Matches image** action; **Save debt** stays blocked until each one is confirmed or corrected. **View image** shows the shared image, held in memory only, for comparison. Paid-payment drafts say when their amount is unchecked.

### KI-035: The To-dos widget has no static picker preview before Android 15

- **Status:** Fixed in v0.15.0
- **Severity:** Low
- **Area:** ui
- **Affects:** to-dos widget (unreleased), Android 14 and older launchers
- **Found:** 2026-11-03
- **Tracking:** none

**Symptoms:** In the launcher's widget picker on Android 14 and older, To-dos shows the app icon instead of a sample widget. Android 15+ shows the generated preview.

**Cause:** `widget_planner.xml` (`app/src/main/res/xml/`) has no `previewImage`. The other widgets' PNG previews were captured on a device, which this change did not have.

**Workaround:** None needed; place the widget to see it.

**Fix:** `widget_planner.xml` now sets `previewImage` to a static preview captured from the synthetic native fixture (#180).

### KI-020: A debug reinstall can leave the app on a blank screen

- **Status:** Fixed in v0.11.2
- **Severity:** Medium
- **Area:** build
- **Affects:** Debug app running during an installDebug update on Android 17 emulator
- **Found:** 2026-10-10
- **Tracking:** none

**Symptoms:** Opening the app after reinstalling can show only the background and system bars. The device snapshot helper cannot read foreground content. Reproduced during two debug installations; release updates and physical hardware have not been verified.

**Cause:** Updating the package kills the running process, and Android relaunches the visible activity itself without a splash screen. The app's launch animation waits for the splash exit listener, which never fires in that case, so the opaque `LaunchSplash` surface stayed over the app and swallowed touches (`app/src/main/kotlin/ph/notifly/android/MainActivity.kt`). A configuration change released it, which ruled out the preference-loading gate in `NotiflyApp`.

**Workaround:** Stop and reopen the debug app after installation.

**Fix:** On Android 12+, the launch animation now starts 1 s after the first ready frame if the splash exit listener has not fired. On an Android 17 emulator, the blank screen reproduced on a foreground `installDebug` before the fix; after the fix the app showed its content on two repeated foreground reinstalls, and a normal cold launch still showed the splash and the animation. Release-build updates and physical hardware were not verified.

### KI-032: Bottom sheets straddle the hinge on a half-folded foldable

- **Status:** Fixed in v0.11.2
- **Severity:** Low
- **Area:** ui
- **Affects:** Book-style foldables half opened (vertical hinge); seen on the Android 17 `notifly_fold` emulator
- **Found:** 2026-10-22
- **Tracking:** none

**Symptoms:** With the device half opened, a bottom sheet was centered on the whole window, so its text and buttons ran across the hinge while the screen behind it sat in one half. The PIN keypad opened from the setup guide took the leading half, away from the guide.

**Cause:** `ModalBottomSheet` and full-window dialogs open in their own window, so they never saw which half their screen used. `FoldableRegion` kept only the screens themselves clear of the hinge.

**Workaround:** Open the device flat while a sheet is showing.

**Fix:** Every bottom sheet goes through `FoldAwareBottomSheet`. `FoldableRegion` and adaptive panes publish their bounds as `LocalFoldAnchor`, and sheets and the PIN keypad open in that half; celebrations use the destinations' half beside the rail (`shared/src/commonMain/kotlin/ph/notifly/ui/FoldableRegion.kt`). Under a tabletop (horizontal) hinge, sheets stay in the region below it.

### KI-028: Opted-in performance traces are sent without scrubbing

- **Status:** Fixed in v0.11.0
- **Severity:** Low
- **Area:** security
- **Affects:** Builds with a Sentry DSN. v0.9.0: users with crash reporting on. Later builds: users with usage statistics on
- **Found:** 2026-10-18
- **Tracking:** none

**Symptoms:** With usage statistics on, every performance transaction is sent.
Nothing is sent with it off. No real data has been seen in a trace, but the
transaction path has no scrubbing, so nothing guarantees that.

**Cause:** `tracingInstrumentation` is on in `app/build.gradle.kts` and
`tracesSampleRate = 1.0`. `setBeforeSendTransaction` in
`shared/src/androidMain/kotlin/ph/notifly/data/diagnostics/CrashReporting.kt`
only checks `usageTransmitting`. Events go through `scrub`, but auto-instrumented
spans such as database, file I/O (descriptions carry file paths) and screen spans pass through unchanged.

**Workaround:** Turn off usage statistics. The fix is either to scrub span
descriptions and data in `setBeforeSendTransaction`, or to drop auto
instrumentation and keep only the manual `error.report` trace.

**Fix:** Performance tracing is disabled in the Gradle instrumentation and SDK sampling
configuration. The transaction callback drops every performance payload, including manual
traces; scrubbed error reporting and allowlisted counters remain opt-in.

### KI-019: Demo navigation returns Home after Android display changes

- **Status:** Fixed in v0.9.0
- **Severity:** Low
- **Area:** ui
- **Affects:** Demo mode, changing Android font size, display size or night mode while viewing Year in review
- **Found:** 2026-10-10
- **Tracking:** none

**Symptoms:** The demo recap returns to Home after a display configuration change. Reproduced with phone and tablet emulator layouts. Real-ledger navigation has not been verified.

**Cause:** Not proven, but narrowed by code analysis. The back stack is a positional `rememberSaveable` (navigation-compose 2.9.x `rememberNavController` is `rememberSaveable`-backed, not a retained ViewModel), remembered inside `key(demo) { rememberNavController() }` (`shared/.../ui/NotiflyApp.kt:171`). The saveable key therefore embeds the `demo` value. `demo` is `rememberSaveable { mutableStateOf(demo) }` (`:151`) whose initial value is the `MainActivity` parameter, always `false` (no `demo` arg is passed). In real mode `demo == false` equals that initial value, so the `key(false)` matches the saved key even if restoration is flaky and the nav always restores. In demo mode `demo == true` differs from the initial `false`; if the first composition pass after recreation reads `demo` before its saved `true` is applied (or the saved value is not consumed), the nav is looked up under `key(false)`, finds nothing, and a fresh controller is created on the start destination (Home). The early returns at `:244-245` (while appearance/onboarded/pinSet load) are ruled out as the direct cause: `SaveableStateRegistry.performSave` retains restored state for composables not composed that cycle, and both `demo` and the nav are remembered before the return. Still needs a real-device check of `demo` and the current route across a config change.

**Workaround:** Reopen Insights and select the review year after changing display settings.

**Fix:** The keyed-controller hypothesis above was wrong: real mode lost its route the same way. Several display changes in quick succession recreated the Activity while `NotiflyApp` was still waiting for appearance, onboarding and PIN state, before `NavHost` had set its graph, so the next save stored an empty back stack. The retained `AppSessionModel` now caches those values and seeds the first frame after recreation, so the graph is set immediately (`ui/NotiflyApp.kt`). `NavigationRestorationTest` fails without the fix. On an emulator, Year in review held through 16 rapid font, density and night-mode changes in both demo and real mode. A recreation right after process death, before preferences first load, is not covered.

### KI-003: Bill reminders do not fire at a fixed time of day

- **Status:** Fixed in v0.9.0
- **Severity:** Low
- **Area:** platform
- **Affects:** All Android versions
- **Found:** 2026-10-04
- **Tracking:** none

**Symptoms:** Bill reminders arrive at varying times of day.

**Cause:** `BillReminderService` runs as a 12-hour periodic `JobScheduler` job,
which cannot target a clock time
(`app/src/main/kotlin/ph/notifly/android/NotiflyApplication.kt`).

**Workaround:** None. Switch to inexact `AlarmManager` if users want a fixed time.

**Fix:** Bill reminders run from a daily inexact `AlarmManager` alarm at 9:00 local time that starts a one-off reminder check (`app/.../service/BillReminderSchedule.kt`). The alarm is re-armed on app start, reboot and clock or time-zone changes; when 9:00 has already passed at reboot, the missed check runs then. Android may still deliver an inexact alarm somewhat after 9:00, especially in Doze.

### KI-002: Biometric unlock needs Android 11+

- **Status:** Fixed in v0.9.0
- **Severity:** Low
- **Area:** security
- **Affects:** Android 8.0–10 (API 26–29)
- **Found:** 2026-09-26
- **Tracking:** none

**Symptoms:** On API 26–29 the app lock offers PIN only; no biometric prompt.

**Cause:** Framework `BiometricPrompt` needs API 30 for `BIOMETRIC_STRONG`
(`app/src/main/kotlin/ph/notifly/android/MainActivity.kt`).

**Workaround:** Use the PIN. Switch to `androidx.biometric` if older devices matter.

**Fix:** The app lock uses `androidx.biometric` with `BIOMETRIC_STRONG`, so Android 8–10 get the biometric prompt too (`MainActivity` is now a `FragmentActivity`). On Android 8–8.1 the library's own fingerprint dialog uses an AppCompat dialog theme from `Theme.Notifly`. The PIN fallback is unchanged.

### KI-027: Home review labels clip at large fonts on narrow phones

- **Status:** Fixed in v0.9.0
- **Severity:** Low
- **Area:** ui
- **Affects:** v0.8.2, narrow Android windows with large font settings
- **Found:** 2026-10-17
- **Tracking:** none

**Symptoms:** At 360 dp width and 1.5 font scale, the Transactions label in
Home's three review shortcuts clips. The shortcut remains accessible by its
full accessibility label and opens the review list.

**Cause:** The review shortcuts retain three columns while the text grows.
Reproduced by `HomeEvidenceTest.lightLarge` and `darkLarge` using synthetic data.

**Workaround:** Open the Transactions tab directly or use the shortcut's icon.

**Fix:** Below a width derived from the font scale, Home's three review shortcuts stack as full-width rows (icon, count, label), so the label is never clipped (`HomeReviews` in `ui/Screens.kt`). Wide layouts and accessibility labels are unchanged.

### KI-026: Some screens cannot retry a failed local data read

- **Status:** Fixed in v0.9.0
- **Severity:** Medium
- **Area:** ui
- **Affects:** Bills, Debts, Year in review, category breakdowns and transaction-editor lookup lists
- **Found:** 2026-10-16
- **Tracking:** none

**Symptoms:** A local database read or row-conversion error on these paths can
stop observation or close the app instead of showing a retry action. Home,
Insights, Transactions and Budgets now expose recoverable read errors. Identified
by source review; no storage fault was injected on a device.

**Cause:** The remaining model flows and editor lookup collectors do not use the
guarded observation path in `ui/ScreenModels.kt` and `ui/DebtModels.kt`.

**Workaround:** Reopen the screen or restart the app after the storage problem
has recovered.

**Fix:** Bills, Debts (including details), Year review, category breakdowns and
transaction/bill/debt editors use guarded reads with retry presentation. Editor
initial loads can also retry; lookup retries retain typed fields. Tests cover
model recovery and initial/refresh retry controls using synthetic storage faults.

### KI-025: Bill and debt editor drafts do not survive process death

- **Status:** Fixed in v0.9.0
- **Severity:** Medium
- **Area:** ui
- **Affects:** Unsaved bill and debt forms; transaction and budget forms now restore saved drafts
- **Found:** 2026-10-16
- **Tracking:** none

**Symptoms:** If Android evicts the app process while a bill or debt form is
unfinished, reopening the form reloads the stored record and loses unsaved edits.
Activity rotation alone retains these fields. Identified by source review;
process-death device verification is pending.

**Cause:** `BillEditorModel` and `DebtEditorModel` keep draft fields in ViewModel
memory without a saved-state bridge (`ui/ScreenModels.kt`, `ui/DebtModels.kt`).

**Workaround:** Save the form before leaving the app for a long period.

**Fix:** Bill and debt editors restore editable fields and validation messages
through the existing saved-state draft mechanism, including bill detail panes.
Successful saves and deletions clear the saved draft. Parcel round-trip tests
cover new and existing forms without writing unsaved edits to the ledger.

### KI-012: Pending line on Home still includes review items from locked accounts

- **Status:** Fixed in v0.9.0
- **Severity:** Low
- **Area:** ledger
- **Affects:** Accounts with "Lock funds" on that have transactions needing review
- **Found:** 2026-10-07
- **Tracking:** none

**Symptoms:** The headline balance leaves out locked accounts, but the
"pending · not counted" line below it totals every transaction needing review,
including ones on a locked account.

**Cause:** `pendingTotal` in `ui/Screens.kt` sums all review rows; the same rows
drive the review count and prompts, which must stay complete.

**Workaround:** Confirm or dismiss the review items; the line then disappears.

**Fix:** Transfers between the user's own accounts are user-triggered, so they are stored `CONFIRMED` on capture, import and save; migration 20→21 confirms transfers that were awaiting review. The pending line now leaves out review rows on locked accounts (`pendingNet` in `ui/Accounts.kt`), while the review count still includes them.

### KI-011: Large category sets can reuse chart hues

- **Status:** Fixed in v0.9.0
- **Severity:** Low
- **Area:** ui
- **Affects:** v0.4.1+, Insights with more than eight categories of one transaction type within a single time window
- **Found:** 2026-10-07
- **Tracking:** none

**Symptoms:** In one window with more than eight categories, some categories share a hue in the donut and legend. Categories shown together in a window get distinct hues up to eight.

**Cause:** The generated categorical palette has eight hues (`tools/generate_colors.py`). `categoryColorSlots` in `shared/src/commonMain/kotlin/ph/notifly/ui/InsightsScreen.kt` keeps categories that share a window on different hues; a window with more than eight categories must reuse them. Expand the generator palette to lift the limit.

**Workaround:** Use category labels and amounts to identify shares.

**Fix:** Each palette has 16 categorical colors per mode in two lightness bands, ordered so the first eight stay the most distinct and neighbors differ in hue and lightness (`tools/generate_colors.py`). The wallpaper theme derives the same 16 at runtime from its primary hue (`ui/theme/CategoryPalette.kt`). Light-mode colors now meet 3:1 against chart surfaces. Categories beyond 16 in one window still reuse colors.

### KI-017: A partial debt credit can't be changed after linking

- **Status:** Fixed in v0.8.0
- **Severity:** Low
- **Area:** ui
- **Affects:** Debts with a payment linked for only part of its transaction
- **Found:** 2026-10-10
- **Tracking:** none

**Symptoms:** After "Link existing" counts only part of a transaction toward a
debt (e.g. ₱5,000 of a `[TEST]` ₱6,000 dinner), the debt page has no way to edit
that amount. Editing the transaction's own amount leaves the credit as it was,
capped at the new amount.

**Cause:** The credit is stored on the link (`DebtPayment.creditedMinor`), and only
the link sheet sets it (`DebtsScreen.kt` `CreditDialog`).

**Workaround:** Unlink the payment on the debt page, then link it again with
"Link existing" and enter the new amount. This failed for payments older than
60 days, which the link sheet does not list.

**Fix:** Each payment row on the debt page has a menu with "Change amount
counted", which edits the credit in place (`DebtRepository.setCredit`).

### KI-009: Search result titles truncate hard in the docked search on tablets

- **Status:** Fixed in v0.7.0
- **Severity:** Low
- **Area:** ui
- **Affects:** Windows at least `WIDTH_DP_MEDIUM_LOWER_BOUND` wide (tablets, foldables, landscape)
- **Found:** 2026-10-10
- **Tracking:** none

**Symptoms:** Open search on Transactions in a medium or wider window with
filters applied. Row titles in the results could cut off after a few letters.

**Cause:** Search results never stacked the amount under the title, unlike the
Home recent list, so the trailing amount and date took the width
(`shared/src/commonMain/kotlin/ph/notifly/ui/Screens.kt`, `TransactionSearchResults`).

**Fix:** Search results stack the amount under the title in narrow rows, using the
same `TransactionRowStackWidth` threshold as Home.

### KI-008: Crash reporting toggle can be on in a build without a Sentry DSN

- **Status:** Fixed in v0.7.0
- **Severity:** Medium
- **Area:** build
- **Affects:** APKs built without `sentryDsn` or `SENTRY_DSN`
- **Found:** 2026-10-09
- **Tracking:** none

**Symptoms:** Crash reporting is enabled in Settings, but no crash reports arrive.

**Cause:** `app/build.gradle.kts` defaults the compiled DSN to an empty string.
`CrashReporting.setEnabled` keeps Sentry disabled for a blank DSN, while Settings
showed the saved preference.

**Fix:** Settings shows "Not available in this build" in place of the switch when
the build has no DSN (`app/src/main/kotlin/ph/notifly/android/MainActivity.kt`,
`SettingsScreen`). Builds with a DSN are unchanged. Release APKs still need the
`SENTRY_DSN` repository secret to send reports.

### KI-016: Hidden transaction amounts can be announced twice

- **Status:** Fixed in v0.7.0
- **Severity:** Low
- **Area:** ui
- **Affects:** Current Android UI when amounts are hidden
- **Found:** 2026-10-10
- **Tracking:** none

_Renumbered from KI-011, which was also used by the chart-hue entry._

**Symptoms:** A screen reader can hear “Amount hidden” in both the transaction
row description and the merged amount child. `RowSemanticsTest` reproduces the
extra announcement after enabling hiding; visible amounts still read once.

**Cause:** The amount child combines `hiddenMoneyModifier` and a separate
semantics-clearing modifier in `shared/src/commonMain/kotlin/ph/notifly/ui/Screens.kt`.

**Resolution:** Clear the decorative amount child before its hidden-money semantics.
The existing row readout keeps the hidden state once and the confirm action separate.
Home review cards also clear their decorative child content.

### KI-005: Transactions docked search exposes a filter chip edge on medium+ widths

- **Status:** Fixed in v0.5.1
- **Severity:** Low
- **Area:** ui
- **Affects:** Windows at least `WIDTH_DP_MEDIUM_LOWER_BOUND` wide (tablets, foldables, landscape)
- **Found:** 2026-10-04
- **Tracking:** #30 (Allowed apps fix only)

**Symptoms:** Open search on Transactions in a medium or wider window. The
edge of a filter chip can show behind the expanded popup.

**Cause:** The exposed edge is a filter chip behind the popup. Filters were hidden
only while both search and the software keyboard were open.

**Fix:** Filters now hide whenever search is expanded, including with a hardware
keyboard or when the software keyboard is dismissed.

### KI-006: Budge import turns each transfer into a separate expense and income row

- **Status:** Fixed in v0.4.1
- **Severity:** Medium
- **Area:** ledger
- **Affects:** Budge CSV imports containing transfers between accounts
- **Found:** 2026-10-05
- **Tracking:** none

**Symptoms:** Budge exports a transfer as two rows (`Transfer to X (Out)` and
`Transfer to X (In)`). Import created an EXPENSE and an INCOME, inflating both
totals once reviewed.

**Cause:** `decodeBudge` mapped each row independently.

**Fix:** Out/In rows on the same date and paid state now merge into one
TRANSFER; an Out larger than its In by up to PHP 100 becomes the fee. Rows with
no partner stay as plain expense or income.

### KI-007: CSV import adds nothing when a category in the file is archived

- **Status:** Fixed in v0.5.0
- **Severity:** High
- **Area:** ledger
- **Affects:** Notifly and Budge CSV imports whose categories match an archived category
- **Found:** 2026-10-07
- **Tracking:** none

**Symptoms:** After tapping Import, the dialog stayed open and nothing was
added. The only feedback was a generic failure snackbar hidden behind the dialog.

**Cause:** `TransactionDao.validated` rejects archived categories for new rows,
so one matching row rolled back the whole import
(`shared/src/commonMain/kotlin/ph/notifly/data/local/TransactionDao.kt`). The
dialog sent the error to a snackbar instead of showing it.

**Fix:** Imports keep a matching archived category, as edits of existing rows
already may, and the category stays archived. Import failures now show inside
the dialog and name the failing row and reason.

## Accepted

### KI-049: Account names on the self-hosted server can be missing, and sending them can ask for a choice

- **Status:** Accepted
- **Severity:** Low
- **Area:** sync
- **Affects:** Self-hosted server sync (unreleased) with a server that accepts account names; the second symptom needs two or more phones
- **Found:** 2026-12-30
- **Tracking:** #313

**Symptoms:** An entry made on the server dashboard or by a webhook stays "Unknown account" there after a phone accepts it. So does a transaction that was waiting under Synced changes during the first sync that sends names. On another phone, a transaction edited or deleted before that phone synced can ask which version to keep, although only an account name was sent. The same can happen after an interrupted sync of names.

**Cause:** Accepting uploads nothing, and an undecided row is not queued for its names (`LedgerDao.enqueueAccountName`). Every upload gives a row a new revision, and the app keeps no copy of the last agreed content to tell that only a name changed (`SyncLedger.store`). See [ADR 0017](docs/adr/0017-bidirectional-self-hosted-sync-contract.md).

**Workaround:** Save the transaction again on the phone to send its account names. Sync every phone before updating one of them. When asked to choose, compare the two versions; neither is lost before the choice.

### KI-030: An allowed SMS or chat app lets other people add fake review items

- **Status:** Accepted
- **Severity:** Medium
- **Area:** capture
- **Affects:** v0.9.0+, any allow-listed app that delivers messages from other people
- **Found:** 2026-10-20
- **Tracking:** #206 (mitigation)

**Symptoms:** Someone who can send you an SMS or chat message shaped like a payment
alert creates a transaction row. It waits in review and never moves the headline
balance, but it can look like a real payment.

**Cause:** Capture trusts the sending package (`sbn.packageName`), not the message
author. SMS and chat apps relay text written by anyone.

**Workaround:** Prefer bank and e-wallet apps. If a bank sends alerts only by SMS, mark the
messaging app as an unverified source and block known sender labels to reduce noise. Labels can be
spoofed, and the filters do not verify the sender; review every resulting transaction and confirm
it against the bank's own app or statement.

### KI-029: Ambiguous alerts from a multi-account app go to its primary account

- **Status:** Accepted
- **Severity:** Low
- **Area:** parser
- **Affects:** Apps with several linked accounts, such as a wallet, savings and credit in one app
- **Found:** 2026-10-20
- **Tracking:** #293

**Symptoms:** An alert that has no last-four digits and no account name can still land on the wrong
account of an app with several. Capture uses the account most often confirmed for that app and merchant,
else the app's primary. The row stays `NEEDS_REVIEW`, and its review card says the account was a default.
That note is gone once the capture log entry is cleared or expires, and confirming from the list does not
show it. Shared images use the primary without the note. A defaulted row that pairs with an opposite leg
from another app becomes a confirmed transfer on the guessed account, and may not show the note.

**Cause:** Nothing in such an alert identifies the account. History (`historyGuess`) and the primary
(`defaultFor`) are guesses, and a tie or an alert with no merchant has only the primary.

**Workaround:** Check the account before confirming. The account editor changes the primary account per
linked app, and a merchant rule can name an account. A transfer confirmed by pairing skips that check:
open it from Transactions and correct its accounts there.

### KI-018: Year review comparisons reflect recorded history and today's budget

- **Status:** Accepted
- **Severity:** Low
- **Area:** ui
- **Affects:** Year in review progress cards
- **Found:** 2026-10-10
- **Tracking:** none

**Symptoms:** Budget wins use the current monthly limit for both years and only completed months with confirmed records. When budgets run weekly, biweekly or by pay period, the overall cap is converted to its monthly equivalent (the same yearly amount), and carry-over is ignored. Missing months are excluded; an incomplete recorded month can still appear within the limit. Debt cards compare confirmed linked payments, not historical balances.

**Cause:** Budget settings and debt balances have no historical snapshots. Edited or deleted records and payment links change the recap (`YearProgress.kt`).

**Workaround:** Keep records complete. Read the comparison labels as recorded activity, not proof of savings or a historical debt balance.

### KI-021: Home-screen widgets use the system font, and square corners before Android 12

- **Status:** Accepted
- **Severity:** Low
- **Area:** ui
- **Affects:** Today's captures, Upcoming bills and Remaining budget widgets; corners on Android 8–11 only
- **Found:** 2026-10-11
- **Tracking:** none

**Symptoms:** Widget text is the device's sans-serif (empty states use its serif
italic) instead of Geist and Fraunces, and figures are not forced tabular. On
Android 8–11 the widgets draw square corners.

**Cause:** Widgets render through RemoteViews, which cannot load the app's font
files or font features. Rounded clipping (`cornerRadius` in
`app/src/main/kotlin/ph/notifly/android/widget/Widgets.kt`) is Android 12+ only,
and a tinted shape drawable would need a new exception to the color rule.

**Workaround:** None needed; colors, icons and the ring/check semantics still
follow the active palette.

### KI-022: Without a current statement, a card's widget due amount is its current balance

- **Status:** Accepted
- **Severity:** Low
- **Area:** ledger
- **Affects:** Bills tab and Upcoming bills widget, credit cards with a due day and an owed balance but no current card statement
- **Found:** 2026-10-11
- **Tracking:** #194 narrowed this to cards without a current statement

**Symptoms:** A `[TEST]` card owing ₱12,480.00 with no statement added shows
"₱12,480.00 owed" on its due day, even when the statement amount is lower or the
card was already paid through another bank. It drops off once the card's balance
is zero. The same happens after the card's next statement day passes until the
new statement is added.

**Cause:** Without a current card statement there is no amount the bank asked
for (`duePayments` in `shared/src/commonMain/kotlin/ph/notifly/domain/model/DuePayment.kt`), so
the Bills tab and the widget label the figure "owed" rather than inventing a due amount.
The card reminder names no amount until there is a current statement (#237).
Installments billed to the card (debts with **Billed to card**) that haven't
billed yet are subtracted, since no statement asks for them; everything else on
the card still counts. Cards with a current statement show its amount still due
on the statement's due date instead.

**Workaround:** Add the card's statement (tap the card on Home → Statement → Add
statement), or confirm the statement draft Notifly prepares from the bank's
notification. Don't add a monthly bill for the statement amount: it shows beside the
card's row, so the card appears twice.

### KI-014: Public holidays don't move paydays automatically

- **Status:** Accepted
- **Severity:** Low
- **Area:** ui
- **Affects:** Anyone who sets a pay schedule on Insights
- **Found:** 2026-10-10
- **Tracking:** #222

**Symptoms:** A payday that lands on a public holiday stays on its scheduled date until the person moves it, so the pay period can start a day or two before the money arrives.

**Cause:** Weekend shifts and payday exceptions are applied (`shared/src/commonMain/kotlin/ph/notifly/domain/model/PaySchedule.kt`), but the app has no holiday calendar, and a holiday alone doesn't say when an employer pays.

**Workaround:** On the Pay schedule screen, tap the payday under Next paydays and pick the day it actually arrives.

### KI-001: iOS cannot capture notifications

- **Status:** Accepted
- **Severity:** High
- **Area:** platform
- **Affects:** iOS (all versions)
- **Found:** 2026-09-20
- **Tracking:** none

**Symptoms:** iOS targets compile, but `IosTransactionSource` always reports
capture as unavailable.

**Cause:** iOS has no API for reading other apps' notifications. A Notification
Service Extension only sees this app's own pushes.

**Workaround:** None. The iOS capture story (bank aggregator, file import, or
manual only) is undecided.

### KI-004: Crash reporting misses very early startup crashes

- **Status:** Accepted
- **Severity:** Low
- **Area:** platform
- **Affects:** Builds with crash reporting or usage statistics turned on
- **Found:** 2026-09-22
- **Tracking:** none

**Symptoms:** A crash before the consent preferences load is not sent
to Sentry. A report queued before the user turns reporting off may still be
sent after they turn it back on.

**Cause:** Sentry only initializes after the opt-in preferences are read from
DataStore. See [`docs/PRIVACY.md`](docs/PRIVACY.md).

**Workaround:** Reproduce early startup crashes with `adb logcat`.

### KI-013: Shared images from some apps give no source app or account

- **Status:** Accepted
- **Severity:** Low
- **Area:** platform
- **Affects:** Android, shared-image import
- **Found:** 2026-10-07
- **Tracking:** none

**Symptoms:** A draft from a shared image asks "Choose an account", and the log
shows "Shared image" as its source.

**Cause:** The source app is taken only when every signal agrees (file owner,
filename shape, a single bank named in the text). Some apps share through a
generic provider with a generic filename, so no signal exists. Receipts without
labeled rows (Amount, Total) fall back to the notification classifier, which was
not trained on receipts, so some shares are logged as unrecognized. See
`docs/SHARE_IMAGE_IMPORT.md`.

**Workaround:** Pick the account in review, or create the transaction manually
from the log entry.

### KI-023: Restoring a backup drops kept notification text and keeps the device PIN

- **Status:** Accepted
- **Severity:** Low
- **Area:** security
- **Affects:** Settings > Back up all data / Restore from backup (Android)
- **Found:** 2026-10-11
- **Tracking:** none

**Symptoms:** After a restore, Notification log entries show no raw text even
if "keep raw text" was on when the backup was made. The app PIN and biometric
unlock are whatever was set on the restoring device, not the backed-up ones.
A backup made by a newer app version is rejected.

**Cause:** Notification text must never leave the device, so the export clears
`raw_captures.body` and `extras` and vacuums the snapshot
(`shared/src/androidMain/kotlin/ph/notifly/data/local/AppBackup.kt`). App-lock
keys are not in the preference allow-list (`AppPreferences.backup`). Room would
wipe a newer schema as a downgrade, so restore refuses it.

**Workaround:** Set the PIN again after restoring on a new device. Update the
app before restoring a backup from a newer version.

### KI-024: Samsung "Sleeping apps" can still stop capture

- **Status:** Accepted
- **Severity:** Medium
- **Area:** platform
- **Affects:** Samsung One UI devices with Device care > Battery > Background usage limits
- **Found:** 2026-10-15
- **Tracking:** none

**Symptoms:** Alerts stop becoming drafts after the phone has been idle, even though
notification access is on and Android's battery exemption is granted. Not verified
on hardware; the emulator has no One UI.

**Cause:** One UI adds its own "Sleeping apps" and "Deep sleeping apps" lists on top
of Android's battery optimization. There is no API to read or change them, so
Notifly cannot detect or fix it.

**Workaround:** In Settings > Battery > Background usage limits, remove Notifly
from the sleeping and deep sleeping lists and add it to "Never sleeping apps".

Settings > Capture health lists this and other maker-specific steps; it cannot detect the setting.
