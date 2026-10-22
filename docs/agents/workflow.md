# Agent workflow

## Setup and checks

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

## Optional Serena code intelligence

For client configuration, pinned versions, runtime diagnostics, and the advisory
hook, read [Serena setup and diagnosis](serena.md). Reference searches on KMP code
require a text-search cross-check; successful connection alone is insufficient.

## Device verification and evidence

Call T3 `device_list`, then `device_open` and retain its exact launcher/config/session
flags. iOS is unavailable on Windows. Check `adb devices -l` and running
instrumentation before choosing an unused emulator; set `ANDROID_SERIAL` explicitly.
Install `:app:installDebug`; this project has `debug`, not `dev`. Manual activity is
`ph.notifly.android.debug/ph.notifly.android.MainActivity`; an older release may also
be installed. Use isolated synthetic/demo data, never edit the user's ledger.

When device work is done, shut down each emulator this session opened: T3 `device_close`
with `shutdown: true`, or `adb -s SERIAL emu kill`. Leave emulators another session opened.

Run the focused UI suite with:

```sh
python tools/run_android_checks.py --serial emulator-5554
```

This builds/installs the shared test APK and runs each selector separately. Repeat
`--class package.Class` or `--class package.Class#method` for focused checks. Use
`--no-build` only for a known current test APK. A zero exit from adb is insufficient:
the runner rejects missing requested classes, failures, zero tests, all-skipped tests,
unmatched starts/completions and inconsistent counts. `temp/android-checks/results.json`
records the requested selectors, actual tests and outcome.

`SankeyLegendUiTest` requires a viewport at least 840 dp wide; it asserts the
measured width so a narrow host cannot silently stand in for an expanded window.
On an unused owned emulator, record its current `wm size` and `wm density`, use
`adb -s SERIAL shell wm size 1000x2200` and `adb -s SERIAL shell wm density 160`,
then run `python tools/run_android_checks.py --serial SERIAL --class ph.notifly.ui.SankeyLegendUiTest`.
Restore the recorded overrides afterwards (`wm size reset` / `wm density reset`
when there were none). Its four light/dark, 360/840 dp cases use 1.5 font scale.
Synthetic captures remain in the test package's external files under
`sankey-evidence/RUN_ID/`; use the run ID from the runner's results to pull them.

The default suite includes `HomeEvidenceTest`: fixed fake accounts/transactions,
explicit light/dark theme and font scales, settled animations, no wall-clock rows or
bills. It writes four captures plus fixture metadata to test-app storage; the runner
pulls them under project-root `temp/` and records commit/dirty state, device/API,
resolution/density, theme/font scale, fixture version and image hashes. Keep the same
fixture and device geometry for before/after comparisons. The screenshots exclude
system chrome. PR CI uploads results/screenshots even on failure.

Capture files, videos and scratch files (PR bodies, JSON inputs) belong under the repo's
ignored `temp/`, never tracked source. Git Bash's `/tmp` is invisible to native Python and Node. Before changing
device configuration, record `adb shell wm density`, `wm size`, `settings get system
font_scale` and `cmd uimode night`, then restore those exact values: `wm density reset`
also drops an override the device already had. Report settings that could not be restored.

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
behaviour (animations, transitions, gestures, snackbars, loading states, multi-step
flows) or when asked. The whole screen is captured, status bar included: use synthetic
data only, turn on Do Not Disturb, and watch the video before attaching it anywhere.

Android emulator. `screenrecord` finalizes the mp4 when `--time-limit` expires (default and maximum
180 s) or on SIGINT; a hard kill can leave an unplayable file.
Agents cannot press Ctrl+C, so run the first command in the background:

```sh
# Start recording (runs on device)
adb -s SERIAL shell screenrecord --time-limit 60 /sdcard/recording.mp4

# Stop recording: Ctrl+C interactively, otherwise send SIGINT, then wait ~1 s
adb -s SERIAL shell pkill -INT screenrecord

# Pull the video, then delete the device copy
mkdir -p temp/recordings
adb -s SERIAL pull /sdcard/recording.mp4 temp/recordings/DESCRIPTIVE_NAME.mp4
adb -s SERIAL shell rm /sdcard/recording.mp4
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
Never uninstall an install you did not make: pick an AVD nobody is running, check
`adb -s SERIAL shell pm list packages`, and get the owner's approval before an uninstall (it erases
that app's data). `avdmanager create avd` can fail on a broken system-image directory; prefer an
existing AVD. Start only emulators you will stop, and always pass `-s SERIAL`.

Share a synthetic `[TEST]` image with `python tools/share_test_image.py share --serial SERIAL`,
then `burst` for a screenshot montage that catches short snackbars (`am start -a SEND` cannot
grant a readable URI). `cleanup` removes the image. Airplane mode: `adb shell cmd connectivity
airplane-mode enable`.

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

Open bugs are fixable; Accepted behaviour is by design, so expect it. `KNOWN_ISSUES.md` is the
source of truth: read the full entry before changing the area, and edit this table in the same
commit as any Open or Accepted entry.

| KI | Status | Expect |
|---|---|---|
| 028 | Open | Opted-in usage traces, including auto-instrumented spans, bypass `scrub`; scrub them before adding spans. |
| 029 | Open | A multi-account app's alert naming no account goes to its primary (`defaultFor`) and stays `NEEDS_REVIEW`. |
| 020 | Open | `installDebug` can leave a blank screen on the Android 17 emulator; force-stop and reopen. |
| 018 | Accepted | Year review compares recorded history against today's budget limit. |
| 021 | Accepted | Widgets use system fonts, and square corners before Android 12. |
| 022 | Accepted | A card's widget due is its current balance until it reaches zero. |
| 014 | Accepted | Pay schedule shifts weekend paydays only. |
| 004 | Accepted | A crash before the consent preferences load goes unreported; read `adb logcat`. |
| 013 | Accepted | Generic-provider images give no source app or account; label-less receipts can log as unrecognized. |
| 015 | Accepted | Bills-tab debt payments are absent from Calendar, the 30-day total and Paid history. |
| 010 | Accepted | A hand-made loan bill duplicates the debt's own payment. |
| 023 | Accepted | Restore drops kept raw text, keeps the device PIN, rejects newer-version backups. |
| 001 | Accepted | iOS cannot capture notifications; its source always reports unavailable. |
| 024 | Accepted | Samsung "Sleeping apps" can still stop capture; remove Notifly from those lists. |

## Delegation and recovery

Read the live provider/model catalog rather than guessing availability. Use the
requested model, or an already authorized fallback. Keep each task ID and a stable
request ID; a task ID alone does not mean the provider started successfully.

Inspect the full tool result: `isError`, textual provider failures/rate limits, status,
terminal status and pending runs. Report queued/starting/running/failed accurately.
When results disagree, resolve with `task_status` before reporting progress. A worker
returning an error has completed no implementation unless its actual diff proves otherwise.
Use `python tools/task_result.py RESPONSE.json` to classify saved delegation/status
responses; it rejects inconsistent running/terminal-failure combinations.

When context recovery reports insufficient allowance, retry with a compact current
state or a fresh scoped task on an authorized provider. Repeating the same oversized
handoff cannot recover it. Read task summaries first; paginate only relevant history.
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
Done: current commit and implemented work
Verified: checks actually completed, current result paths
Remaining steps: exact pending work and task IDs/statuses
Limitations: failed/unavailable verification
Resume commands: executable commands with explicit paths/serials
```

Replace superseded current-state fields instead of appending contradictory versions.
Keep any necessary history below a clearly marked History heading. Reviews and
investigations are read-only and create no handoffs/scratch files.

## Review and PR

Use `.github/pull_request_template.md`, conventional commit title, applicable sections
and checklist lines. For a new PR use `master`; for existing PRs retain their base.
Before creation review the full diff against that base with `codex-review`: empty/zero
inputs, duplicates, rounding/sums, nulls, privacy and migration numbering. Use body
files to preserve multiline text. Link every worked-on PR with T3 `link_pull_request`.

Report implementation separately from verification. `python tools/test_summary.py` sums JVM
results per module after a Gradle test run. Record measured test counts,
skips, warnings, missing checks and known limitations; no performance claims without
measurements. For monitoring, use T3's watcher rather than custom polling loops.
