"""Run focused UI checks on an explicitly selected device and collect synthetic evidence."""
import argparse
import datetime
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import uuid

from android_device_claim import require_claim

ROOT = Path(__file__).resolve().parents[1]
PACKAGE = "ph.notifly.shared.test"
DEFAULT_CLASSES = ["ph.notifly." + name for name in
                   ("data.local.StorageSecurityTest", "data.local.BackupRestoreSyncCredentialTest",
                    "data.local.ReconciliationBackupTest", "ui.UnsavedLeavePromptTest", "ui.ExactMoneyTest",
                    "ui.DynamicColorTest", "ui.HomeAccountsTest", "ui.HomeEvidenceTest", "ui.BugReportUiTest",
                    "ui.LaunchRouteLockTest")]


def parse_result(output, selector):
    """Validate AndroidJUnitRunner status records, including adb's exit-zero failures."""
    records, fields, final_code = [], {}, None
    for line in output.splitlines():
        if line.startswith("INSTRUMENTATION_STATUS: "):
            key, _, value = line.removeprefix("INSTRUMENTATION_STATUS: ").partition("=")
            fields[key] = value
        elif line.startswith("INSTRUMENTATION_STATUS_CODE: "):
            records.append(dict(fields, code=int(line.rsplit(": ", 1)[1])))
            fields = {}
        elif line.startswith("INSTRUMENTATION_CODE: "):
            final_code = int(line.rsplit(": ", 1)[1])
    expected_class, _, expected_method = selector.partition("#")
    completed = [r for r in records if r["code"] <= 0 and "test" in r]
    matching = [r for r in completed if r.get("class") == expected_class and
                (not expected_method or r["test"] == expected_method)]
    failures = [r for r in records if r["code"] in (-1, -2)]
    errors = []
    if final_code != -1 or "INSTRUMENTATION_FAILED" in output or "shortMsg=" in output:
        errors.append("Instrumentation did not finish normally")
    if failures:
        errors.append("Instrumentation reported a failed test")
    if not matching:
        errors.append("Requested class or method did not execute")
    elif not any(r["code"] == 0 for r in matching):
        errors.append("Requested tests were all skipped")
    declared = {int(r["numtests"]) for r in records if r.get("numtests", "").isdigit()}
    if declared and (len(declared) != 1 or len(completed) != next(iter(declared))):
        errors.append("Reported test count does not match completed tests")
    started = {(r.get("class"), r.get("test")) for r in records if r["code"] == 1}
    finished = {(r.get("class"), r.get("test")) for r in completed}
    if started - finished:
        errors.append("A started test has no completion record")
    return {"selector": selector, "tests": matching, "errors": errors, "passed": not errors}


def command(args, timeout=60):
    if args[0] == "adb":
        claim = require_claim(args[2])
        args = ["adb", "-t", claim["transport"], *args[3:]]
    result = subprocess.run(args, cwd=ROOT, text=True, encoding="utf-8", errors="replace",
                            stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=timeout)
    if result.returncode:
        raise RuntimeError(f"Command failed ({result.returncode}): {args}\n{result.stdout}")
    return result.stdout


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True, help="Explicit emulator serial claimed by NOTIFLY_DEVICE_SESSION")
    parser.add_argument("--class", dest="classes", action="append", help="Repeat for each Class or Class#method")
    parser.add_argument("--no-build", action="store_true", help="Install existing test APK without rebuilding")
    parser.add_argument("--output", type=Path, default=ROOT / "temp/android-checks")
    args = parser.parse_args()
    selectors = args.classes or DEFAULT_CLASSES
    if len(set(selectors)) != len(selectors):
        parser.error("Duplicate selectors would overwrite evidence")
    if any(not re.fullmatch(r"[\w.]+(?:#[\w]+)?", s) for s in selectors):
        parser.error("Invalid test selector")
    output = args.output.resolve()
    if not output.is_relative_to(ROOT / "temp"):
        parser.error("Evidence output must be inside the project's temp directory")
    output.mkdir(parents=True, exist_ok=True)
    run_id = uuid.uuid4().hex
    report = {"runId": run_id, "selectors": selectors, "results": [], "errors": []}
    adb = ["adb", "-s", args.serial]
    try:
        claim = require_claim(args.serial)
        report["deviceClaim"] = claim
        if command(adb + ["get-state"]).strip() != "device":
            raise RuntimeError("Selected device is not ready")
        # device_open returns before boot completes; TimeoutExpired fails the run after 5 minutes.
        command(adb + ["wait-for-device", "shell",
                       'while [ "$(getprop sys.boot_completed)" != 1 ]; do sleep 2; done'], timeout=300)
        if not args.no_build:
            wrapper = ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew")
            command([str(wrapper), ":shared:assembleDebugAndroidTest"], timeout=1800)
        # A freshly booted CI emulator can take over a minute to install.
        command(adb + ["install", "-r", str(ROOT / "shared/build/outputs/apk/androidTest/debug/shared-debug-androidTest.apk")],
                timeout=300)
        report.update(commit=command(["git", "rev-parse", "HEAD"]).strip(),
                      dirty=bool(command(["git", "status", "--porcelain"]).strip()), serial=args.serial,
                      device=command(adb + ["shell", "getprop", "ro.product.model"]).strip(),
                      api=command(adb + ["shell", "getprop", "ro.build.version.sdk"]).strip(),
                      resolution=command(adb + ["shell", "wm", "size"]).strip(),
                      density=command(adb + ["shell", "wm", "density"]).strip(),
                      capturedAt=datetime.datetime.now(datetime.timezone.utc).isoformat())
        # One process for all selectors; adb is invoked directly, so cmd.exe never splits the commas.
        instrument = adb + ["shell", "am", "instrument", "-w", "-r", "-e", "class", ",".join(selectors),
                            "-e", "evidenceRunId", run_id,
                            PACKAGE + "/androidx.test.runner.AndroidJUnitRunner"]
        raw = command(instrument, timeout=900)
        if "shortMsg=Process crashed" in raw and "INSTRUMENTATION_STATUS_CODE: 1" not in raw:
            # A cold emulator can kill the first instrumentation process before any test starts.
            (output / "instrumentation-crashed.txt").write_text(raw, encoding="utf-8")
            raw = command(instrument, timeout=900)
        (output / "instrumentation.txt").write_text(raw, encoding="utf-8")
        for selector in selectors:
            result = parse_result(raw, selector)
            report["results"].append(result)
            print(f"{selector}: {'PASS' if result['passed'] else 'FAIL'} ({len(result['tests'])} tests)")
        if any(s.split("#")[0] == "ph.notifly.ui.HomeEvidenceTest" for s in selectors):
            remote = f"/sdcard/Android/data/{PACKAGE}/files/evidence/{run_id}"
            evidence = output / run_id
            command(adb + ["pull", remote, str(evidence)])
            captures = []
            for metadata in sorted(evidence.glob("*.json")):
                capture = json.loads(metadata.read_text(encoding="utf-8"))
                if Path(capture["file"]).name != capture["file"] or not capture["file"].endswith(".png"):
                    raise ValueError("Invalid screenshot filename in fixture metadata")
                screenshot = evidence / capture["file"]
                capture.update(path=str(screenshot.relative_to(output)),
                               sha256=hashlib.sha256(screenshot.read_bytes()).hexdigest())
                captures.append(capture)
            requested_evidence = [s for s in selectors if s.split("#")[0] == "ph.notifly.ui.HomeEvidenceTest"]
            expected = 4 if "ph.notifly.ui.HomeEvidenceTest" in requested_evidence else len(set(requested_evidence))
            if len(captures) != expected:
                raise RuntimeError(f"Expected {expected} fixture captures, found {len(captures)}")
            report["captures"] = captures
    except (RuntimeError, OSError, subprocess.TimeoutExpired, ValueError) as error:
        report["errors"].append(str(error))
        print(error, file=sys.stderr)
    report["passed"] = not report["errors"] and len(report["results"]) == len(selectors) and all(
        result["passed"] for result in report["results"])
    (output / "results.json").write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    return 0 if report["passed"] else 1


if __name__ == "__main__":
    sys.exit(main())
