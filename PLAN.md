# Build plan

Working plan for Claude Code. Rules and constraints live in `CLAUDE.md` — read
that first; this file is only the order of work.

Visual spec: `DESIGN.md`. Behavioural spec: the app's demo mode, plus the original
`docs/prototype.html` (removed in `3cbed37`; `git show 3cbed37~1:docs/prototype.html`), which covers flows demo mode does not yet.
When this plan says "match the prototype", it means that interaction, not a pixel copy.

## Phase 4 — Theme check

Cheap, and catches token mistakes before they're baked into twenty screens.

- [x] A debug screen rendering all four palettes in light and dark side by side
- [x] Swatches for every role plus `accents.income` / `accents.expense`
- [ ] Compare against the Theming page in the Figma file
- [x] Palette choice persists via DataStore

**Done when:** all four palettes render and match Figma.

---

## Phase 5 — Screens on fake data

Build against seeded fakes. Do **not** touch the listener yet — you don't want
to debug a service that only fires when a real notification arrives.

Navigation first, then screens in this order:

- [x] Nav graph: onboarding → auth → main (bottom nav) → detail/edit → log
- [x] Home — balance card, review prompt, recent list
- [x] Transactions — filter chips (All / Needs review / Income / Expense)
- [x] Add / Edit — validation rejects empty description and non-positive amount
- [x] Delete — confirmation dialog, undo via snackbar
- [x] Settings — allow-list entry, offline switch, theme picker
- [x] Allow-list — per-app toggles
- [x] Onboarding + permission slides
- [x] Auth — login / signup, plus "continue offline"

Implementation checks pass for seeded demo flows. Cloud auth is not yet configured;
production sign-in reports this explicitly. Full device interaction review remains pending.

One ViewModel per screen. `StateFlow<UiState>` for state, `SharedFlow<Event>`
for navigation and snackbars. Never put navigation in `UiState`.

**Done when:** every flow in the prototype works against fake data.

---

## Phase 6 — Notification log

Build this before wiring the real listener. It's the only debugging surface once
captures start arriving, and you'll want it working first.

- [x] Log screen listing captures newest-first
- [x] Four result states, colour-coded (Parsed / Needs review / Not recognised / Ignored)
- [x] Raw body with the matched amount and direction keyword highlighted
- [x] Expand shows amount, direction, merchant, source, plain-language reason
- [x] "Create transaction manually" on unrecognised entries, prefilled with the source text
- [x] "Keep raw text on device" switch → calls `redactBodies()` when turned off
- [x] Clear log action

**Done when:** you can seed a fake capture and see it rendered correctly.

---

## Phase 7 — Real capture

- [x] `NotificationCaptureService` writes through `CaptureRepository`
- [x] Parsed drafts become transactions with `NEEDS_REVIEW` — never auto-confirm
- [x] Permission flow: `Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS`, then verify
      on resume via `NotificationTransactionSource.isAvailable()`
- [x] Handle the user returning with it still disabled
- [x] `requestRebind()` on reconnect; show real connection state in Settings
- [x] Allow-list populated from installed apps (`QUERY_ALL_PACKAGES`)
- [x] Verify dedupe against an app that updates one notification repeatedly
- [x] Grep the codebase for any log statement that could carry notification text
- [x] Battery-optimisation exemption prompt (4th onboarding page) to mitigate OEM
      process-killers — not required for capture, `PowerManager.isIgnoringBatteryOptimizations`

Room regression verifies duplicate delivery creates one unconfirmed transaction and
defaults to no retained body. Device delivery/reconnect checks remain pending (no device attached).

Test with GCash and Maya on a real device. Emulators won't give you real
notification traffic.

**Done when:** a real payment notification lands in the app as Needs review.

---

## Phase 8 — Offline and sync

Local queue and confirmed-only payload boundary implemented and tested. Recommended
backend: Supabase. Authentication, WorkManager delivery, and progress/completion rings
remain pending a configured backend and authenticated delivery contract. No changes
are acknowledged or shown as synced without a successful server response.

- [x] Every write goes to Room first; no network in the write path
- [x] Pending-change queue with a count
- [ ] WorkManager sync worker on Android, constrained to connectivity
- [ ] Progress ring on the account avatar, driven by the queue draining
- [ ] Ring closes into the confirmed tick on completion (`accents.confirmed`, not green; see `DESIGN.md`)
- [x] Confirmed transactions only in the sync payload — assert this in a test

**Done when:** airplane mode → edits → reconnect drains the queue visibly.

---

## Phase 9 — Confidence tiers

Deferred deliberately; needs real capture data from Phase 7 to tune.

- [ ] Duplicate detection: same amount + near-same timestamp across two apps
- [ ] "Merge or keep both?" prompt
- [x] Transfer handling excluded from spending totals
- [x] Bundle the compact on-device classifier for Android direction suggestions and non-transaction filtering; keep uncertain predictions and account ownership in review.

Verified existing SQL exclusion with a real Room regression. Other confidence-tier
items remain deferred as specified above: there are no real GCash/Maya samples yet
to validate duplicate windows, hold/final-payment reconciliation, or learned rules.
- [ ] Pre-auth holds reconciled when the final amount posts
- [ ] Per-app learned rules, inspectable and deletable from the allow-list

---

## Phase 10 — Ship

- [x] Release build with R8, verify nothing reflective breaks
- [x] Play Store justification for `QUERY_ALL_PACKAGES` and notification access
- [x] Privacy policy stating on-device parsing explicitly
- [x] Launcher icons, adaptive icon, splash
- [ ] Accessibility pass: TalkBack labels, 48dp targets, contrast
- [x] `@Preview(locale = "ar")` RTL check

R8 release compilation and Android lint pass; release runtime checks still require
a device. Added Arabic RTL preview, explicit accessibility labels and native 48dp
controls; TalkBack, large-font rendering, and contrast/Figma review remain pending.
Privacy and Play Store declaration drafts are in docs/PRIVACY.md and docs/PLAY_STORE.md;
publishing needs operator contact, policy URL, signing secrets and Play review.
Android backup/device transfer explicitly exclude the local ledger and notification data.

---

## Not doing yet

**iOS.** The targets are declared so `commonMain` stays honest, but there's no
`iosApp/` and shouldn't be until the iOS capture story is decided. iOS cannot
read other apps' notifications; it needs a bank aggregator, file import, or
manual entry. That's a product decision, not a coding task.

---

## First session prompt

> Read CLAUDE.md and PLAN.md. Work Phase 0 only. Get `./gradlew :app:assembleDebug`
> succeeding — fix version resolution first, then compilation. Tell me every
> version you changed and why. Don't start Phase 1.

---

## Material 3 Expressive compliance audit

Source baseline: Compose Multiplatform, Material 3, and adaptive navigation
suite `1.13.0-alpha01`; Android artifact maps to Material 3
`1.5.0-alpha27`. Newer Android-only APIs are outside this shared-source
baseline. [Release](https://github.com/JetBrains/compose-multiplatform/releases/tag/v1.13.0-alpha01)

- [x] Set compile SDK 37; retain min SDK 26, target SDK 36, Kotlin and AGP.
- [x] Use `MaterialExpressiveTheme` defaults for typography, shape, and motion; remove fixed navigation transition timings.
- [x] Generate complete light/dark schemes and semantic roles from the four existing primary seeds with local Material Color Utilities tooling.
- [x] Show eight palette/mode combinations and representative selected, disabled, and error controls in Theme Gallery.
- [x] Use interactive Material list items for transaction selection, grouped settings, and the home review prompt.
- [x] Name the expanded/collapsed add FAB, attach field errors, focus invalid fields, and make onboarding scrollable.
- [x] Use `TimePickerDialog` with input toggle and device clock format; preserve UTC date conversion.
- [x] Give Transactions its contextual top app bar and confirm bulk deletion.
- [x] Use scrollable filter chips and replace spending progress bars with amount list rows.
- [x] Consume scaffold padding and let each destination's scaffold own its FAB and snackbar.
- [x] Match swipe icon foregrounds to containers and expose equivalent accessibility actions.
- [x] Announce log expansion state and use the grouped toggle row for retention.
- [x] Replace legacy extended icons with official Material Symbols SVG resources and add tooltips to icon-only actions.
- [x] Check text/container contrast in all eight schemes, including selected and semantic roles.
- [x] Add and compile focused Android Compose tests for selection, FAB labels, editor/auth errors, picker, bulk delete, and log semantics.
- [x] Run `:shared:testDebugUnitTest`, `:app:lintDebug`, `:app:assembleDebug`, and `:app:assembleRelease`; dependency resolution contains Material 3 and navigation suite `1.13.0-alpha01` with AndroidX Material 3 `1.5.0-alpha27`.
- [ ] Run the focused Compose tests on a device or emulator.
- [ ] Review every screen at narrow phone, landscape, and tablet sizes; 100%/200% fonts; light/dark; RTL; keyboard open; gesture/three-button navigation.
- [ ] Verify TalkBack labels, state announcements, keyboard focus, and minimum 48dp targets on a device.
- [x] Final source review: interaction modifiers and extended Material Icons are absent; controls use Material components and application slot content.

---

## Foldable audit fixes (2026-10-03)

Source: `/impeccable audit` of `98d2055` on a Pixel 9 Pro Fold emulator
(`notifly_fold`, API 37, inner display 2076×2152, light and dark). Score 13/20.
The cover screen, tabletop posture, 1.3 font scale and live TalkBack were not
verified. Do those in the final step.

**Before starting:** `t3code/tablet-p2` and `canary` already have work on
large screens: a Bills tab, a list-detail pane, and a discard dialog seen on a
newer build. Compare against them first. Tick any item already fixed there and
don't build it twice.

### P1 — must fix

- [x] **Same-day manual entries silently skip the balance.** New manual entries
  default to 00:00 (`ScreenModels.kt:189`). "Reconcile balance now" is on by
  default and stamps `balanceAsOf = now` (`LedgerScreens.kt:150`).
  `accountBalances` only counts `occurredAt > balanceAsOf` (`Accounts.kt:14`).
  So anything entered today, after creating or reconciling an account, does not
  move the headline balance.
  - Default a new entry's time to the current local time, not `"00:00"`.
  - In the editor, when the chosen account's `balanceAsOf` is on or after the
    entry's date and time, show supporting text on the Date/Time field: "Before
    this account's balance date — won't change its balance."
  - `commonTest`: an entry saved with the editor's defaults right after a
    reconcile changes `accountBalances`. Keep the strict `>` and test the
    boundary.
- [x] **One stretched column across the hinge on expanded width.** Only the nav
  rail adapts. The cards, 1800px buttons and fields, and list rows all cross the
  hinge.
  - Add `material3-adaptive-layout`; only `navigation-suite` is on the classpath
    today.
  - Transactions: `ListDetailPaneScaffold`, with the list in one pane and the
    editor in the other. It respects the hinge from `currentWindowAdaptiveInfo()`.
  - Home: two panes on expanded width. Hero, review tray and accounts on the
    left; recent on the right.
  - Forms, onboarding and settings: cap content at about 600dp and center it.
  - Move the FAB into the rail header on expanded width.
- [x] **Demo data regenerates whenever the activity is recreated.**
  `NotiflyApp.kt:52-55` holds the demo repositories in `remember(demo)`, and
  `MainActivity` declares no `configChanges`. Theme switches, folding and
  resizing all reseed the data and drop the user's confirms. This was observed
  on a theme switch.
  - Hold the demo repositories (and the `demo` flag) in an activity-scoped
    `ViewModel`.
  - Compose test: recreate with `StateRestorationTester`; the demo balance and a
    confirmed row survive.
- [x] **TalkBack hears each transaction row twice, and confirmed rows have no
  status word.** The row sets a custom `contentDescription`, and its merged
  children are read as well, e.g. "Lazada refund, ₱837.02, needs review, M,
  Lazada refund, GCash wallet · Income · …, +₱837.02". Confirmed rows never say
  "Confirmed", which breaks the PRODUCT.md rule that state is never conveyed by
  colour or icon alone.
  - Change `TransactionRow` to set one description in this order: title, signed
    amount with "income/expense", account, category, date, status ("Confirmed"
    / "Needs review").
  - Remove the semantics of the avatar, title, supporting text and amount slots
    with `clearAndSetSemantics {}`. The confirm `IconButton` must stay
    separately focusable.
  - Apply the same pattern to `AccountRow` and to the onboarding `SampleSlip`
    card.
  - Compose test: assert the row's description, including "Confirmed" and
    "Amount hidden" when amounts are hidden.

### P2

- [x] **Unsaved edits are lost on Back.** Already on master (`EditorDestination`). The editor exits without asking. Add
  a `BackHandler` with a dirty check against the initial `EditorState`, and a
  "Discard changes?" dialog.
- [x] **The Review button opens the "All" filter.** Make it navigate to
  `transactions?filter=review`, with `TransactionsModel` taking an initial
  filter.
- [ ] **Onboarding creates accounts.** In progress on another branch; not in this change. Step 5 "Accounts" (`onboarding-accounts`)
  comes after the app picker. It reuses the account editor, and saving
  returns to that step. The step is optional ("Skip for now").
- [x] **The editor's "Create an account" link.** Return the new id through
  `savedStateHandle`, auto-select it, and clear "Choose an account.".
  Done without `savedStateHandle`: the link opens `account/0`, saving pops back
  to the editor, and the editor picks the one newly added account.
- [x] **Toasts instead of snackbars** at `MainActivity.kt:51`,
  `MainActivity.kt:81` and `CsvExport.android.kt:18`. Send these messages to
  the destination's `SnackbarHostState`. `TransactionDataControls` already has
  an `onMessage` to reuse.
- [x] **The avatar initial is the raw first character.** "[TEST] Wallet" shows
  "[", and TalkBack reads it aloud. Use the first letter or digit, fall back to
  a symbol, and make the avatar decorative.
- [x] **Settings copy.**
  - "1 changes waiting to sync" → pluralize it.
  - The "Account" row (sign-in) sits next to "Accounts" (bank accounts). Rename
    the first to "Sign-in & sync".
  - Explain what turning "Offline mode" off does while sync isn't configured,
    or disable the switch.
- [x] **App picker rows announce "checkbox" but draw a Switch.** Give the
  toggleable row `Role.Switch`.

### P3

- [x] Square-cornered tinted slabs on the account form toggles and the Accounts
  list rows. Use grouped list shapes (DESIGN.md: nothing sharp).
- [x] Pending rows tint the whole supporting line tertiary. Tint only the
  "Needs review" words (DESIGN.md, Transaction Row).
- [ ] Right edges don't line up between section totals, row amounts and "See
  all". Not done: needs a call on whether text buttons, row trailing and
  totals align to the text edge or the container edge.
- [x] Onboarding step 4 is the only step with a top app bar, and its gutter
  drops from 24dp to 16dp. Match steps 1–3.
- [x] The "Transactions" rail label touches the rail edge. The rail is now the
  96dp collapsed wide rail; labels stay on one line and shrink at large text.

### Verify

- [x] `:shared:allTests`, `:shared:testDebugUnitTest`, `:app:assembleDebug`.
  The `ModelNotificationParserTest` cases need the gitignored local
  `notification_model.json` and fail without it.
- [x] Emulator `notifly_fold`: run unfolded, then cover
  (`adb shell svc power stayon true`, `cmd device_state state 0`, capture with
  `screencap -d <cover display id>`), then tabletop (`state 1`), then
  `state reset`.
  - Don't use `adb emu fold`; it crashed qemu on this host.
- [x] Fold and unfold with a half-filled `[TEST]` form and in Demo mode. Both
  survive. The first attempt lost the form once; four later attempts (keyboard
  open, closed, mid-word) kept it and it did not reproduce.
- [x] `font_scale 1.3` and dark mode on Home, Transactions and the editor, then
  restore `1.0`. Long single-word titles still break mid-word in the 360dp
  panes at 1.3.
- [ ] TalkBack on a device: row readouts, confirm action, filter chips, app
  picker.
- [ ] Re-run `/impeccable audit` and record the new score here.
