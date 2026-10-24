# Definition of done

Run the checks in `docs/agents/workflow.md` → Setup and checks that the change
touched: `tools/check_money.py`, the `tools/` unit tests, Android unit tests,
`:app:assembleDebug`, and `:app:lintDebug :shared:lintDebug`.

Use `.\gradlew.bat` in PowerShell. `allTests` includes iOS targets, so use the
Android tasks on Windows/Linux; iOS checks require macOS. Kotlin compilation
provides type checking. Check current Serena availability rather than assuming
a previous language-server failure still applies.

## Gates specific to this project

- **Never change parser behaviour to make a test pass.** The tests in
  `NotificationParserTest` encode intended behaviour; a failure means the parser
  is wrong, not the test.
- After touching capture/log/sync code, grep for log statements that could
  carry notification text:
  `rg -n "Log\.|println" app/src shared/src`. Inspect each match:
  package names and counts only, never bodies, never at DEBUG.
- After touching anything on the sync path, confirm no raw body and no
  `NEEDS_REVIEW` row can reach a payload.
- UI work cannot be verified by the agent without a device/emulator — say so
  explicitly instead of claiming a visual result, and check the intended
  behaviour against `DESIGN.md` and the app's demo mode.
- Report implementation and verification results separately in the PR. Keep
  unperformed device or backend checks explicit; release gates live in
  `docs/PLAY_STORE.md`.
- For user-requested PR or audit media, follow the evidence rules in
  `docs/agents/workflow.md` (Device verification and evidence); verify `temp/` is
  ignored with `git check-ignore` before collecting files, and inspect staged paths
  before committing.
