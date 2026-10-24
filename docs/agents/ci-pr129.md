# PR #129: Windows runner recovery recipe

Evidence checked 2026-10-24. This is a historical, verified recovery, not a claim
that today's runner still has the same configuration. Do not provision WSL, install
packages, move AVDs or delete runner files merely because this recipe names them.

## Evidence and limits

- [PR discussion and author testing statement](https://github.com/kryoware/notifly/pull/129):
  the author reports local WSL scans and all checks passing on `465a3c9`.
  Retrieved issue comments are bot summaries; review and inline-comment APIs returned
  no entries. These summaries are corroboration, not execution evidence.
- Initial commit `d7bcc7f5a279251687f46a267d333b708dc79071` used `ubuntu-latest`
  for the security job. [Run 39648106801](https://github.com/kryoware/notifly/actions/runs/39648106801)
  is recorded as failed, with no steps in the job metadata. Retrieving its log returns
  `log not found: 119980019199`. The actual initial failure cause is unavailable;
  hosted-runner billing, scheduling or scanner failure must not be inferred.
- [Attempt a5a3803](https://github.com/kryoware/notifly/commit/a5a3803c4f72ecb2f4ca9d72bc6d1d59ac25ab05)
  switched to `[self-hosted, Windows, X64]`, PowerShell piping LF-normalized Bash
  into `Ubuntu-26.04`, Linux uv, Python 3.12 and mobsfscan 1.0.1.
  [Security run 39827261088](https://github.com/kryoware/notifly/actions/runs/39827261088)
  succeeded. This was an executed fix, not just a proposed workflow edit.
- [Android run 39827260847](https://github.com/kryoware/notifly/actions/runs/39827260847)
  then failed in the isolated-emulator step: process exit code 1. Its `ui-evidence`
  artifact (ID `12447721674`) contains `emulator.log`: available **6395.62 MB**, needed
  **7372.80 MB** at `C:\actions-runner\_work\_temp\notifly-avd-39827260847-1\notifly_ci.avd`.
  An earlier emulator `hasSufficientDiskSpace` check said OK; that was insufficient.
- [Remedy 465a3c9](https://github.com/kryoware/notifly/commit/465a3c9ef29e4045521d9649cd2696448ed7c03f)
  moved per-run AVD storage from `RUNNER_TEMP` to `D:/actions-runner-avd`, changed
  the guarded cleanup's expected path to match, and recorded both C: and D: capacity.
  [Android run 39828744409](https://github.com/kryoware/notifly/actions/runs/39828744409)
  succeeded: boot 71 s; ExactMoney 1, DynamicColor 1, HomeAccounts 5, HomeEvidence 4,
  BugReportUi 2 tests passed (13 total). Test/build/lint also succeeded.
- [Security run 39828744578](https://github.com/kryoware/notifly/actions/runs/39828744578)
  succeeded on the same head: log shows CPython 3.12.14, `errors: []`, `results: {}`.
  Both successful workflows identify runner `KRYOWARE-SFF`. This confirms those
  historical invocations, not comprehensive security coverage or today's health.

## Reuse and current prerequisites

Read [workflow ownership/build guidance](workflow.md) and [security scan policy](security.md)
first. The implementations are `.github/workflows/ci.yml` and `security-scan.yml`;
`run_android_checks.py` validates instrumentation, `android_device_claim.py` protects
devices, and `device_doctor.py` diagnoses agent-device locks, not runner capacity.
None previously checked runner storage/WSL prerequisites; `ci_runner_doctor.py`
adds only a read-only snapshot. No callers, workflow configuration or app data change.

At the incident: Windows X64 self-hosted account, JDK 17, Android 37.0 Google APIs
x86_64 image, private `notifly_ci` AVD, 2 cores/2048 MiB RAM, 720x1600 at 320 dpi,
`disk.dataPartition.size=4G`, software GPU, cold boot. The image still required more
than 4 GiB for userdata. WSL registration and Linux home/cache belong to the account
running the job; an interactive user's successful probe is not service-account proof.
The venv was `$HOME/.cache/notifly/mobsfscan-1.0.1`; uv was `$HOME/.local/bin/uv`.

## Diagnose, then choose a remedy

1. Read the **current** workflow at the failing SHA; record SHA, job URL, account,
   runner name/labels, SDK/image, AVD root, disk capacity and concurrent workload.
   Run from the repository root under the actual runner account (PowerShell):

   ```powershell
   whoami
   Get-PSDrive C,D
   python tools/ci_runner_doctor.py --avd-root 'D:/actions-runner-avd' --sdk "$env:ANDROID_HOME"
   wsl.exe --list --verbose
   ```

   Substitute the current workflow's root and SDK. The diagnostic does not boot WSL,
   write a test file, install anything or invoke adb. Missing files/commands are
   reported; exit zero means a snapshot was collected, not readiness. The historical
   capacity comparison is only a lower-bound observation, not a safe free-space budget.
   It checks the nearest existing ancestor when the AVD root does not exist; a missing
   mount or drive needs manual verification. SDK filenames reflect the historical
   Windows image; compare them with the current workflow before interpreting them.

2. Collect logs and artifacts, which may expire (UI evidence retention was 7 days):

   ```powershell
   gh pr view 129 --comments
   gh pr diff 129
   gh run view RUN_ID --json headSha,jobs,conclusion
   gh run view RUN_ID --log-failed
   gh run download RUN_ID -n ui-evidence -D temp/pr129-evidence
   ```

   Inspect `disk.txt`, `emulator.log`, `emulator.err` and `results.json` if present.
   Missing evidence is unavailable, not proof a phase passed. Capture current logs
   before retrying. Never export real ledger data or raw notifications.

3. If a WSL scan is relevant, and the runner owner permits starting that distribution,
   inspect its tools without installing them:

   ```powershell
   wsl.exe --distribution Ubuntu-26.04 --exec bash -lc 'id; test -x "$HOME/.local/bin/uv" && "$HOME/.local/bin/uv" --version; venv="$HOME/.cache/notifly/mobsfscan-1.0.1"; "$venv/bin/python" --version; PATH="$venv/bin:$PATH" command -v semgrep; "$venv/bin/mobsfscan" --version'
   ```

   Substitute today's configured distribution/cache. Inspect every result: the final
   shell exit alone does not validate earlier probes. Native Windows scanning was
   deliberately avoided because libsast skips semgrep code rules there. Keep venv
   `bin` on PATH and preserve both scanner exit status and JSON `errors` rejection;
   scanner exit zero alone is insufficient. Use the current workflow's exact scan
   invocation for a later authorized execution; it installs packages and writes JSON,
   so it is deliberately excluded from this diagnostic.

4. For a matching userdata-space failure, have the runner owner select a sufficiently
   capacious writable volume with headroom for concurrent jobs. The validated remedy
   was moving the **private per-run** AVD and its guarded cleanup together to D:,
   not reducing tests, sharing a live AVD or deleting unrelated files. Review today's
   workflow before proposing the same edit. Infrastructure changes require an explicit
   decision; this document and diagnostic make none.

5. After an authorized fix, require completed successful scan/build/UI jobs at the
   intended SHA, empty scanner errors with the configured findings policy, a real
   emulator boot and validated nonzero requested test counts. Retain results and
   synthetic evidence. Follow current device claims and cleanup guards; never copy
   historical raw launch/cleanup code around today's ownership controls.

## When to revalidate

This recipe becomes stale with runner/account changes; different WSL distro/home,
uv/Python/MobSF/libsast/semgrep versions; PATH or source-set/suppression changes;
SDK/image/emulator/userdata changes; disk mappings, quotas, permissions or parallelism;
or workflow boot/claim/cleanup/test-selector changes. Current workflows already include
device claims added after this incident. Re-measure capacity and rerun the actual jobs;
neither the old green checks nor the diagnostic establishes current runner readiness.

Self-check: `python tools/ci_runner_doctor.py --self-check` exercises existing and
missing nested paths without requiring a runner, WSL or Android device.

Local verification on 2026-10-24: self-check passed. An interactive `kryoware`
snapshot with `D:/actions-runner-avd` and `%LOCALAPPDATA%/Android/Sdk` found
661104783360 free bytes, all three SDK files and registered `Ubuntu-26.04`;
`java` was unavailable on this shell's PATH. This is not a runner-service snapshot
or a WSL/tool execution check. No scan, emulator boot or CI rerun was performed.
