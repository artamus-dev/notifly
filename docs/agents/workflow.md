# Agent workflow

## Setup and checks

For Windows runner WSL scan or emulator disk failures, use the
[PR #129 recovery recipe and read-only diagnostic](ci-pr129.md).

Use the committed wrapper, JDK 17 and SDK versions in `gradle/libs.versions.toml`.
Keep working dependencies/wrapper unchanged during setup. Run:

```sh
python tools/setup_agent.py
python tools/check_money.py
python -m unittest discover -s tools -p 'test_*.py'
./gradlew :shared:testDebugUnitTest :app:testDebugUnitTest :app:assembleDebug :app:lintDebug :shared:lintDebug
```

PowerShell uses `.\gradlew.bat`. `allTests` includes iOS targets and requires macOS.
The money guard follows naming conventions and direct local aliases; it is not a
Kotlin type checker. Review indirect/interprocedural money flows for exactness too.

`setup_agent.py` obtains the authenticated GitHub numeric ID/login and sets only
repository-local `user.email` to its noreply address and `core.hooksPath` to
`.githooks`, whose `pre-push` rejects non-SemVer tags. `--check` verifies effective
author and committer identities, including environment overrides. Offline use
accepts previously verified `--github-id ID --github-login LOGIN`. Keep global Git
settings unchanged. Run `--check` before committing.

## Database worktrees

Before switching builds on the same installation or merging schema changes:

1. Bring the database-preservation fix into every worktree sharing that installation.
   Historical builds with destructive downgrade fallback can still erase newer data;
   run those builds only with isolated synthetic data. Different worktrees using the
   same application ID share installed app storage.
2. Reconcile migrations against the latest `master` and the intended merge base. Give
   independent, unshipped schema changes distinct versions and a complete migration path;
   preserve shipped migration numbers and schema history. A larger version code does
   not make incompatible database schemas compatible.
3. Run `MigrationTest` and `DatabasePreservationTest` through `:shared:testDebugUnitTest`.
   Completion requires supported upgrades to retain data and incompatible versions or
   same-version identities to fail without erasing it. Keep the ledger intact and install
   a compatible build if opening fails; clearing storage or uninstalling erases that ledger.

The storage control is documented in [Security](security.md#storage-and-windows).
For build publication and Android update ordering, follow
[Release numbering](../PLAY_STORE.md#release-numbering).

## Optional Serena code intelligence

For client configuration, pinned versions, runtime diagnostics, and the advisory
hook, read [Serena setup and diagnosis](serena.md). Reference searches on KMP code
require a text-search cross-check; successful connection alone is insufficient.

## Device verification and evidence

Already-running emulators are occupied unless the user explicitly assigns one or
its verified claim belongs to this session. Idle screens, no instrumentation, an
agent-like AVD name, or a single connected device do not establish availability.
Inventory is read-only; device interaction requires ownership. If no permitted
AVD is available, continue builds/unit tests and report device checks as pending.

Use `tools/android_device_claim.py` for ownership. Its atomic registry lives at
`~/.agents/android-devices/`, shared by all worktrees under the same OS account.
Claims identify session UUID, AVD, serial, boot ID, ADB transport and whether the
session launched it. A changed boot or transport invalidates access (including
ordinary ADB reconnects); stop for recovery instead of silently rebinding. Claims
never expire automatically.
`tools/agent_avds.json` designates the local pool (`notifly_agent_1`, `notifly_agent_2`)
plus `notifly_ci` for CI's private AVD. Pool membership does not authorize taking
an already-running instance. Keep personal AVDs outside this list.

1. Call T3 `device_list` and inspect `adb devices -l`. Set
   `$env:NOTIFLY_DEVICE_SESSION` to this session's handoff UUID. Inspect the pool and
   existing claims with `python tools/android_device_claim.py list`.
2. Run `python tools/android_device_claim.py boot` (optionally
   `--avd notifly_agent_2`). It selects a stopped, unclaimed installed pool AVD and
   an available console/ADB port pair starting at 5580, reserves both, and boots
   without snapshots. It verifies the launched process reports the reserved console port over a private
   loopback handshake before binding the claim.
   The JSON result includes the serial and log under `temp/emulators/`. T3
   `device_open` does not expose a port parameter, so the helper launches via the SDK.
   On failure it stops only its launch process (including its Windows child processes); if cleanup cannot establish that the
   serial is absent, it retains the claim and reports recovery details. Never clear
   that claim to get around a failure. Running or unresponsive AVDs are left alone.
3. Set `$env:ANDROID_SERIAL` to the returned serial, then call T3 `device_open` for that
   exact running device to display it. Retain every returned launcher/config/session
   flag for `agent-device`. iOS is unavailable on Windows.
4. Before direct ADB, Gradle install, T3 device interaction or `agent-device` commands,
   run `python tools/android_device_claim.py check --serial SERIAL` and stop on failure.
   Address claimed devices with the verified `adb -t TRANSPORT` from the claim;
   never fall back to another device or use global `adb kill-server` as recovery.
   The UI runner, image helper and Android sync probe enforce the claim check and
   transport pin themselves. Build the development variant (`debug`, not
   `dev`); use `:app:installDebug` with the pinned `ANDROID_SERIAL`. Manual activity
   is `ph.notifly.android.debug/ph.notifly.android.MainActivity`.
5. Restore settings before cleanup. For an emulator this session launched, require
   `python tools/android_device_claim.py check --serial SERIAL --shutdown` to pass,
   then T3 `device_close` with `shutdown: true` or `adb -t TRANSPORT emu kill`. Wait until
   that serial disappears, then `python tools/android_device_claim.py release --serial SERIAL`.
   `boot` records the launch process ID; release also refuses while that emulator process
   runs, so an ADB disconnect alone never frees the AVD.
   For a borrowed emulator, leave it running and release only its claim.

For an explicit user assignment of an already-running emulator, replace step 2
with `python tools/android_device_claim.py assign --serial SERIAL --user-assigned`.
The flag records the assignment; it is not permission to infer one. Another owner's
claim still blocks assignment. Record assignment and claim details in the handoff.
CI retains its existing private AVD launch: `reserve --avd notifly_ci --serial SERIAL`
before starting its process, then `bind --serial SERIAL` only after that process
successfully boots. The lower-level commands also support a manually launched pool
AVD; bind is an attestation that this session launched the reserved device, not an
inference from finding it running.

After a crash, inspect the owning handoff/process and registry; request an explicit
handover if the owner cannot release. Never delete a claim or registry lock based
on its age. A failed reservation can be released by its owner when its serial is
absent. These are cooperative guards, not an OS sandbox: direct tools can bypass
checks, so keep the same ownership rule in every launch and cleanup path.

Use isolated synthetic/demo data, never edit the user's ledger. An older release
may also be installed; owning a device does not authorize deleting existing data.

Run the focused UI suite with:

```sh
python tools/run_android_checks.py --serial SERIAL
```

With `NOTIFLY_DEVICE_SESSION` set and the serial claimed, this builds/installs the
shared test APK and runs the selectors in one instrumentation process. Repeat
`--class package.Class` or `--class package.Class#method` for focused checks. Use
`--no-build` only for a known current test APK. A zero exit from adb is insufficient:
the runner rejects missing requested classes, failures, zero tests, all-skipped tests,
unmatched starts/completions and inconsistent counts. `temp/android-checks/results.json`
records the requested selectors, actual tests and outcome.

`SankeyLegendUiTest` requires a viewport at least 840 dp wide; it asserts the
measured width so a narrow host cannot silently stand in for an expanded window.
On a claimed emulator, record its current `wm size` and `wm density`, use
`adb -t TRANSPORT shell wm size 1000x2200` and `adb -t TRANSPORT shell wm density 160`,
then run `python tools/run_android_checks.py --serial SERIAL --class ph.notifly.ui.SankeyLegendUiTest`.
Restore the recorded overrides afterwards (`wm size reset` / `wm density reset`
when there were none). Its four light/dark, 360/840 dp cases use 1.5 font scale.
Synthetic captures remain in the test package's external files under
`sankey-evidence/RUN_ID/`; use the run ID from the runner's results to pull them.

The default suite includes `LaunchRouteLockTest` (launch routes wait for unlock) and
`HomeEvidenceTest`: fixed fake accounts/transactions,
explicit light/dark theme and font scales, settled animations, no wall-clock rows or
bills. It writes four captures plus fixture metadata to test-app storage; the runner
pulls them under project-root `temp/` and records commit/dirty state, device/API,
resolution/density, theme/font scale, fixture version and image hashes. Keep the same
fixture and device geometry for before/after comparisons. The screenshots exclude
system chrome. PR CI uploads results/screenshots even on failure.

Capture files, videos and scratch files (PR bodies, JSON inputs) belong under the repo's
ignored `temp/`, never tracked source. Git Bash's `/tmp` is invisible to native Python and Node. Before changing
device configuration, record `adb -t TRANSPORT shell wm density`, `adb -t TRANSPORT shell wm size`,
`adb -t TRANSPORT shell settings get system font_scale` and `adb -t TRANSPORT shell cmd uimode night`,
then restore those exact values: `wm density reset` also drops an override the device already had.
Report settings that could not be restored.

Known failures, so a red run is not misread as a regression:

- `ExpressiveControlsTest#timePickerCancelPreservesValueAndConfirmUpdatesIt` fails with
  "Failed to inject touch input" on the Android 17 emulator images, on `master` too.
- `ExpressiveControlsTest#expandedSearchHidesFiltersAfterKeyboardDismissal` fails on the
  Android 17 `notifly_fold` emulator at both its own and phone width, at `dfeb8a4` too.
- `BulkActionsAtomicTest` can miss its UI event under heavy parallel Gradle load; rerun
  the class alone before treating it as a failure.
A passing test does not prove manual expanded-window, iOS, Figma or sync verification.

### Recording video evidence

Screenshots are the default. Record a video only for motion- or timing-dependent
behavior (animations, transitions, gestures, snackbars, loading states, multi-step
flows) or when asked. The whole screen is captured, status bar included: use synthetic
data only, turn on Do Not Disturb, and watch the video before attaching it anywhere.

Android emulator. `screenrecord` finalizes the mp4 when `--time-limit` expires (default and maximum
180 s) or on SIGINT; a hard kill can leave an unplayable file.
Agents cannot press Ctrl+C, so run the first command in the background:

```sh
# Start recording (runs on device)
adb -t TRANSPORT shell screenrecord --time-limit 60 /sdcard/recording.mp4

# Stop recording: Ctrl+C interactively, otherwise send SIGINT, then wait ~1 s
adb -t TRANSPORT shell pkill -INT screenrecord

# Pull the video, then delete the device copy
mkdir -p temp/recordings
adb -t TRANSPORT pull /sdcard/recording.mp4 temp/recordings/DESCRIPTIVE_NAME.mp4
adb -t TRANSPORT shell rm /sdcard/recording.mp4
```

iOS simulator (macOS host only, once an iOS app exists):

```sh
# Start recording; stop with Ctrl+C / SIGINT
mkdir -p temp/recordings
xcrun simctl io UDID recordVideo temp/recordings/DESCRIPTIVE_NAME.mp4
```

### Verifying a release (R8) build on a device

Release shares the application ID `ph.notifly.android` with whatever release the AVD already
carries, and signing keys differ, so `adb install -r` fails with `INSTALL_FAILED_UPDATE_INCOMPATIBLE`.
Never uninstall an install you did not make: use the ownership workflow above,
check `adb -t TRANSPORT shell pm list packages`, and get the owner's approval before an
uninstall (it erases that app's data). `avdmanager create avd` can fail on a broken
system-image directory; use a stopped, reserved pool AVD. Pass `--serial SERIAL` to ownership
helpers and tool CLIs; use verified `-t TRANSPORT` for direct ADB.

Share a synthetic `[TEST]` image with `python tools/share_test_image.py share --serial SERIAL`,
then `burst` for a screenshot montage that catches short snackbars (`am start -a SEND` cannot
grant a readable URI). `cleanup` removes the image. Airplane mode:
`adb -t TRANSPORT shell cmd connectivity airplane-mode enable`.

`OcrModelPackagingTest` (app `androidTest`) fails when `traineddata` is compressed in the packaged
app: the library module's `noCompress` does not carry over, so keep both settings.

### Windows shell

Working-tree files are CRLF: match it when editing from scripts, or text replacements silently miss.
Git Bash `/tmp` is not Windows Python's `/tmp`: pass `$(cygpath -w PATH)` to `adb push` and Python,
and set `MSYS_NO_PATHCONV=1` for `adb shell` paths starting with `/`.

### Device service recovery

For a registration error, diagnose without changing state:

```sh
python tools/device_doctor.py --state-dir ABSOLUTE_AGENT_DEVICE_STATE
```

A legacy regular-file `daemon.lock` can conflict with newer directory-lock versions.
The following recovery uses the exact recorded legacy CLI version's supported stop
command, verifies its PID is absent and its lock bytes unchanged, then archives the
file beside its original path. It never kills processes or recursively removes state:

```sh
python tools/device_doctor.py --state-dir ABSOLUTE_AGENT_DEVICE_STATE --repair-legacy-lock --legacy-cli ABSOLUTE_OLD_AGENT_DEVICE_MJS
```

Retry T3 `device_list`/`device_open` after recovery. An existing lock directory is
left untouched; it is not proof of a healthy service. If T3's hub still fails, retain
its exact error and use SDK tooling for supported verification. T3 hub restart and
oversized provider handoff fixes belong to T3, whose source is outside this repo.
Stop after one unchanged failure/retry; continue independent work instead of polling
or repeating the same repair. Never remove another session's locks or stop its emulator.

## App catalog

`shared/src/commonMain/composeResources/files/app_catalog.json` lists known finance apps and recommended
apps. Add a package only after checking its Play Store page (`play.google.com/store/apps/details?id=`);
never guess an ID. `AndroidAppCatalogTest` validates the file. Installed apps read the bundled copy, and
other users get a change within a day of it merging to `master`, via the raw GitHub URL.

## Known issues digest

Open bugs are fixable; Accepted behavior is by design, so expect it. `KNOWN_ISSUES.md` is the
source of truth: read the full entry before changing the area, and edit this table in the same
commit as any Open or Accepted entry.

| KI | Status | Expect |
|---|---|---|
| 046 | Open | On wide screens, leaving Transactions drops an unsaved side-pane form. |
| 044 | Open | A count-based mission created after a purchase is split counts each line. |
| 041 | Open | Only PHP transactions sync to the self-hosted server. |
| 037 | Open | The server URL must be typed; there is no mDNS discovery. |
| 036 | Open | Automatically matched mission expenses keep counting after unlinking; no individual exclusion exists. |
| 033 | Open | Loan OCR can misread `₱` as a leading `1`; `LoanParser` blanks it only where a printed total covers the amount. |
| 031 | Open | Palette, theme, PIN, pay schedule or reminders changed in demo mode stay set afterwards. |
| 029 | Open | A multi-account app's alert naming no account goes to its primary (`defaultFor`) and stays `NEEDS_REVIEW`. |
| 030 | Accepted | An allowed SMS or chat app lets anyone add a fake review item; capture trusts the sending package. |
| 018 | Accepted | Year review compares recorded history against today's budget limit. |
| 034 | Accepted | Missions count confirmed expenses and explicitly linked transfers without subtracting refunds. |
| 021 | Accepted | Widgets use system fonts, and square corners before Android 12. |
| 022 | Accepted | A card's widget due is its current balance until it reaches zero. |
| 014 | Accepted | Public holidays don't move paydays; the person sets a payday exception by hand. |
| 004 | Accepted | A crash before the consent preferences load goes unreported; read `adb logcat`. |
| 013 | Accepted | Generic-provider images give no source app or account; label-less receipts can log as unrecognized. |
| 015 | Accepted | Bills-tab debt payments are absent from Calendar, the 30-day total and Paid history. |
| 010 | Accepted | A hand-made loan bill duplicates the debt's own payment. |
| 023 | Accepted | Restore drops kept raw text, keeps the device PIN, rejects newer-version backups. |
| 001 | Accepted | iOS cannot capture notifications; its source always reports unavailable. |
| 024 | Accepted | Samsung "Sleeping apps" can still stop capture; remove Notifly from those lists. |

## Delegation and recovery

For T3 tool discovery, task/thread ownership, resume recovery and one consolidated
parent result, read [T3 tools](t3-tools.md). Preserve task IDs across interrupted turns.

Read the live provider/model catalog rather than guessing availability. Use the
requested model, or an already authorized fallback. Keep each task ID and a stable
request ID; a task ID alone does not mean the provider started successfully.

Inspect the full tool result: `isError`, textual provider failures/rate limits, status,
terminal status and pending runs. Report queued/starting/running/failed accurately.
When results disagree, resolve with `task_status` before reporting progress. A worker
returning an error has completed no implementation unless its actual diff proves otherwise.
Use `python tools/task_result.py RESPONSE.json` to classify saved delegation/status
responses. Add `--details` to separate original/latest results from current execution
and readiness; add `--thread THREAD.json` only with a saved `t3_thread_read` response
for that task's child thread. Pending children prevent completion; a distinct later
run can supersede an earlier failure. Unexposed resume scheduling remains unknown.

Before delegation, handoff updates, quota/context recovery or review, read
`~/.agents/tools/agent-task.md`. Read task summaries first; paginate relevant history.
For T3 review rounds create a new delegated task, not a message to its backing thread.

Worktree-isolated agents may write only inside their own worktree: have each write its
result file there (e.g. `temp/agents/<id>-result.md`) and collect it when integrating.
Run at most three implementation agents in parallel; more trips shared rate limits and
each runs its own Gradle daemons. A paused agent's worktree can be pruned; its branch
survives, so recreate the worktree from that branch or relaunch with a restart note.

Before an agent writes its result for a shared target branch, it fetches again and rebases
if the target moved; other sessions push to build branches while it works.

Compose resource processing regenerates `shared/src/commonMain/composeResources/files/aboutlibraries.json`
(`shared/build.gradle.kts`); CI fails when the committed copy is stale. Commit a diff there
only with a dependency change; otherwise restore the file before committing.

Handoffs live at the exact worktree-specific Git path returned by
`git rev-parse --path-format=absolute --git-path handoffs`. Follow environment rules
for creation before implementation/delegation and read-back verification. Keep the
same session path; update only your own. Current state comes first:

```text
Session ID: ...
Absolute handoff path: ...
Worktree: ...
Branch: ...
Done: implemented scope and commit or identified uncommitted changes
Verified: commands completed, outcomes, tested revision and result paths
Remaining steps: pending scope and task/run IDs; blockers with cause and unblock action
Limitations: failed/unavailable verification
Resume commands: executable commands with explicit paths/serials
```

Replace superseded current-state fields instead of appending contradictory versions.
Keep any necessary history below a clearly marked History heading.

Implementation progress belongs to the coordinating agent's `.claude/PROGRESS.md`;
delegated implementers update only their own handoffs. Keep the shared progress
record under 30 lines, with done, next step, exact resume commands and blockers.
Reviews, audits and investigations are read-only: they create no progress files,
handoffs or scratch files.

For performance evidence and focused tests, read [Performance evidence](performance.md).

## Review and PR

Use `.github/pull_request_template.md`, applicable sections and checklist lines.
`python tools/check_conventions.py` enforces these rules locally and in CI
(`.github/workflows/conventions.yml`; Dependabot PRs are exempt):

- Commits: `type(scope): subject`; types feat, fix, refactor, perf, docs, test, chore, ci, build, spike.
- Branch: `<type>/<slug>` with a lowercase slug, e.g. `feat/123-bulk-delete`.
- PR title: commit style with the GitHub issue last, never in the scope: `feat(widgets): add goals (#123)`.
- PR body: a filled Summary and a `Ticket: #123` line.

Check before pushing: `python tools/check_conventions.py --title "<title>" --branch <branch> --body-file <file> --commits origin/master..HEAD`.
For a new PR use `master`; for existing PRs retain their base.
Before creation review the full diff against that base with `codex-review`: empty/zero
inputs, duplicates, rounding/sums, nulls, privacy and migration numbering. Use body
files to preserve multiline text. Link every worked-on PR with T3 `link_pull_request`.

Report implementation separately from verification. `python tools/test_summary.py` sums JVM
results per module after a Gradle test run. Record measured test counts,
skips, warnings, missing checks and known limitations; no performance claims without
measurements. For monitoring, use T3's watcher rather than custom polling loops.

### Actions minutes

The organization's free plan includes 2,000 Linux minutes a month, shared by all its private
repositories, and every job rounds up to a full minute. When they run out, jobs fail within seconds
with no steps and no log; that is not a code failure.

Before opening a PR or marking one ready, read the minutes used this month (needs an organization
owner's login) and the current variable:

```sh
gh api organizations/artamus-dev/settings/billing/usage --jq '[.usageItems[] | select((.unitType | ascii_downcase) == "minutes" and (.date | startswith(now | strftime("%Y-%m")))) | .quantity] | add // 0'
gh variable list
```

- Over 1,700 used: run `gh variable set SKIP_UI_EVIDENCE --body true`, which turns off the emulator
  on every PR, and list the emulator checks under "Not run" in the PR body.
- 1,700 or less with the variable set: run `gh variable delete SKIP_UI_EVIDENCE`.
- 2,000 used: jobs cannot start without a paid budget. Put local results in the PR body and tell the user.

To spend fewer minutes:

- Keep work in progress as a draft PR: Android CI and the security scan skip drafts. Push in batches.
- Pushes to master run only unit tests and the debug build. Lint and the emulator run on PRs.
- Retargeting a stacked PR to master starts neither Android CI nor the security scan. Before merging it,
  push to it, or close and reopen it.
- Before tagging a release, run every check on master: `gh workflow run ci.yml` and
  `gh workflow run security-scan.yml`. Keep about 60 minutes for these and the release build.
