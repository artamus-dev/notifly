# Performance evidence

Use this when investigating CPU, memory, slow screens or capture backlogs. Start with
the existing checks, then measure the affected operation on synthetic data. Static
complexity and host SQLite query plans are evidence about work, not measured Android
latency or memory savings.

## Deterministic checks already run in CI

`.github/workflows/ci.yml` runs `:shared:testDebugUnitTest`; these checks are part
of that task, with no separate benchmark runner or machine-speed threshold:

- `ScreenComputationTest.transactionCollectorsShareOneSubscriptionStopAfterGracePeriodAndRestartWithLatestRows`:
  two collectors of one model share a source, the source stops after the five-second
  grace period, and resubscription receives current data.
- `ScreenComputationTest.transactionSearchAndFiltersChangeRowsWithoutResubscribingOrReadingSourceAgain`:
  search/filter changes produce the right rows without another source subscription
  or source emission.
- `AppDatabaseTest.confirmed since filters before limiting and orders by occurrence then creation`:
  the production Room query applies status/time filters, inclusive cutoff, ordering
  and row limit (including zero) against 460 synthetic rows.
- Existing `ScreenComputationTest` dispatcher checks and `TransactionCsvTest`
  size-limit/round-trip cases remain in the same suite.

Run just the relevant classes with the committed wrapper and JDK 17:

```powershell
.\gradlew.bat :shared:testDebugUnitTest --tests ph.notifly.ui.ScreenComputationTest --tests ph.notifly.data.local.AppDatabaseTest --console=plain --warn
```

These tests protect existing contracts. They do not establish repository-wide flow
sharing, stopped-Activity collection behavior, bounded CSV export memory, or linear
Budge transfer matching. When fixing those audit findings, add an assertion that
fails on the old path: subscription/query counts, visited-candidate counts, or the
maximum returned batch size. Do not lock known excessive work into a passing budget.
Use fake/test instrumentation rather than adding counters to production telemetry.

## Fixed, synthetic large-ledger input

The in-app demo and `DemoTransactions` are useful UI fixtures but too small for
history scaling. This PowerShell recipe writes a CSV accepted by the existing v1
import format. Its names are marked `[TEST]`, amounts are exact minor units, dates
are fixed, and its row count stays within the 10,000-row parser cap. There are no
real account names, notification bodies or images.

```powershell
@'
import csv
from datetime import datetime, timedelta, timezone
from pathlib import Path

rows = 10_000  # Repeat the same experiment with 1_000.
assert 0 < rows <= 10_000
path = Path(f"temp/performance/ledger-{rows}.csv")
path.parent.mkdir(parents=True, exist_ok=True)
columns = ["title", "amount_minor", "currency", "type", "status", "category",
           "occurred_at", "created_at", "source_app", "note", "from_app", "to_app"]
base = datetime(2024, 1, 1, tzinfo=timezone.utc)
with path.open("w", newline="", encoding="utf-8") as out:
    writer = csv.writer(out)
    writer.writerow(columns)
    for i in range(rows):
        at = (base + timedelta(days=i % 730, milliseconds=i)).isoformat(timespec="milliseconds").replace("+00:00", "Z")
        writer.writerow([f"[TEST] Performance {i}", 100 + i % 50_000, "PHP",
                         "INCOME" if i % 10 == 0 else "EXPENSE", "NEEDS_REVIEW",
                         "Other", at, at, "", "", "", ""])
with path.open(newline="", encoding="utf-8") as source:
    reader = csv.reader(source)
    assert next(reader) == columns
    assert sum(1 for row in reader if len(row) == len(columns)) == rows
assert path.stat().st_size < 5_000_000
print(path)
'@ | python -
```

Import through the normal UI into an isolated test installation and select a
`[TEST]` account. Rows enter review; for confirmed-history/Insights experiments,
confirm those synthetic rows through the UI and record the confirmed count. For
current-period Insights select the fixture's 2024–2025 range, not the wall-clock
month. Use separate equivalent test installations or delete only the fixture's
`[TEST]` rows between sizes. Never clear/uninstall an installation containing user
data to make a benchmark convenient. Record the CSV SHA-256 and exact row counts;
a duplicate import is not a larger fixture.

This CSV exercises ordinary history, not transfer pairing. For that path extend
the existing Budge fixture in `TransactionCsvTest` with unmatched outbound legs,
then exact/fee/ambiguous partner groups; retain paid-state, arrival-order and
single-use-partner assertions. Test 100, 1,000 and 10,000 rows with operation
counts before making a speed claim.

## Owned-device profiling recipe

1. Follow [device ownership](workflow.md#device-verification-and-evidence):
   inventory, reserve a stopped designated AVD, set `NOTIFLY_DEVICE_SESSION`,
   retain the verified serial and ADB transport, and open it in T3's device panel.
   No available owned device means profiling is pending, not passed.
2. Build/install the `debug` variant using the workflow's pinned serial. Record
   commit/dirty diff, build variant, classifier availability, SDK/device image,
   resolution, density, font scale and fixture hash. Keep these fixed between runs.
3. Use Android Studio's **System Trace** for CPU scheduling and frame timing.
   Use **Java/Kotlin Allocations** or a heap dump for object retention. These
   allocation tools require a debuggable build. Debug measurements compare like
   builds; they do not establish release performance.
   See [Android profiling requirements](https://developer.android.com/studio/profile)
   and [system traces](https://developer.android.com/studio/profile/cpu-profiler).
4. Run one untimed warm-up, then three equivalent recorded runs. Separate first-use
   classifier/model loading from warm parsing. Keep each trace short (30–60 s).
   Export recordings under `temp/performance/<case>/<run>/`.
5. Take process memory snapshots before and after the operation using the transport
   returned by the verified claim; this is a snapshot, not a heap-peak measurement:

   ```powershell
   python tools/android_device_claim.py check --serial SERIAL
   # Continue only if the ownership check succeeded. Replace TRANSPORT from that claim.
   adb -t TRANSPORT shell dumpsys meminfo -a ph.notifly.android.debug
   ```

   The fields and units are documented in
   [Android memory assessment](https://developer.android.com/topic/performance/memory/guide/tools-overview).
   Capture native memory as well as Java heap for OCR/photo investigations.

Use these cases to test the audit's concrete mechanisms:

- No widgets versus one widget: 60 seconds idle, then a fixed synthetic capture burst.
- Foreground Insights versus Activity stopped for more than five seconds: same burst.
- 1,000 versus 10,000 transactions: Home load, ledger search, range changes and export.
- Empty versus large unresolved backlog: identical synthetic transfer candidates,
  including an old receipt and ambiguous matches.
- Photo rows and dense OCR: fixed synthetic images, first import versus warm import.

Do not inject real financial notifications, upload traces containing private data,
disable encryption, lower password hashing work, or bypass consent for performance.
Restore device settings and follow owned-device cleanup after collection.

## Evidence receipt

For each before/after pair record:

- Commit, dirty changes, variant, device/transport, settings and fixture SHA-256.
- Exact steps, row counts/statuses, active widgets, visible screen and warm/cold state.
- CPU time over the same interval; allocation bytes/counts; PSS/RSS snapshots and
  separately captured peaks; retained objects; frame timing from the trace.
- All runs, not just the fastest, plus trace paths and any skipped checks.
- Which deterministic regression assertion protects the mechanism after the fix.

No device baseline was collected by the retrospective tooling change. The initial
performance audit's 13 runtime findings remain separate optimization work.

