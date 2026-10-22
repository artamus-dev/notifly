# Transactions, goals, and debts screen audit

Date: 2026-10-22. Mode: Operate. Scope: transaction ledger/search/selection, goal list/detail, and debt list/detail. This is a refinement of the existing Ube Material 3 Expressive system. Editor business rules, financial calculations, capture, storage, and sync are unchanged.

## Platform conformance verdict

These are native Compose surfaces with Material lists, chips, dialogs, search, top bars, and actions. The audit found a destructive-action inconsistency for TalkBack and cramped compact layouts at large text. The changes align those paths with existing Notifly components and [Material list guidance](https://m3.material.io/components/lists/specs). This is a source and emulator assessment, not a claim of complete TalkBack or hardware certification.

## Audit health

Scores are bounded engineering assessments, not measured performance benchmarks.

| Dimension | Before | After | Evidence and limit |
|---|---:|---:|---|
| Accessibility | 3/4 | 3/4 | Labelled actions, scalable text, confirmation parity; live TalkBack traversal remains unchecked. |
| Performance | 3/4 | 3/4 | Lazy keyed lists, existing Compose animation APIs, no new dependency; no frame-time profiling. |
| Appearance and theming | 4/4 | 4/4 | Material color roles, signed tabular money, opaque centavos, light/dark captures. |
| Platform conformance | 3/4 | 4/4 | TalkBack delete now uses the same Material confirmation as swipe. |
| Adaptivity | 2/4 | 3/4 | Debt/payment amounts stack, chips wrap, detail actions respond to width and font scale; physical fold transitions remain unchecked. |
| Total | **15/20** | **17/20** | **Good**; remaining confidence limits are listed below. |

## Findings and disposition

Four findings: one P1, two P2, one P3. No P0 found within the inspected paths.

1. **P1 · Accessibility/conformance · Delete bypassed confirmation.** In `Screens.kt`, `TransactionsScreen` passed TalkBack's Delete transaction custom action directly to `model.delete`, while swipe used `deleteTarget`. A screen-reader user could delete without the decision shown to a touch user. Both now open the same confirmation dialog. The regression exercises cancellation, retention, confirmation, and removal. Addressed by polish.
2. **P2 · Adaptivity · Trailing debt amounts squeezed names.** `DebtsScreen.kt` placed remaining money and payment money beside titles at every width. The 360dp, 1.5 font-scale captures show BPI Salary Loan and GCash to Mama broken into narrow columns. Both now reuse the transaction row's 420dp threshold to place money in supporting content. Payment options remain an independent 48dp action. Addressed by polish/adapt.
3. **P2 · Adaptivity · Fixed rows crowded filters and detail actions.** Debt filter chips and goal/debt action pairs stayed horizontal at large text. Chips now flow onto another line; action pairs stack below `360 × fontScale` dp. Goal/debt headlines reuse Home's existing exact-money auto-sizing range. Addressed by polish/adapt.
4. **P3 · Motion · State-change continuity was inconsistent.** Debt row/detail progress now uses the goal spring/snap pattern, and remaining money reuses `AnimatedMoney`. Stable goal/debt list keys receive placement transitions as records change sections. Transaction placement now attaches to the swipe container, the direct lazy-list child, so the background and content move together. No stagger, decorative loop, money interpolation, or new animation dependency was introduced. Addressed by animate.

## Patterns to preserve

- Transactions already provide the reusable narrow-row, multi-selection, avatar crossfade, and accessibility-action patterns.
- Goals already provide restrained spring progress with an explicit snap path.
- `AnimatedMoney` displays the exact `Long` target immediately, preserves centavo contrast, masks hidden amounts, and relies on Compose's system duration-scale handling for its brief settle.
- Read failures preserve loaded data; pending debt payments stay separate from counted progress. Goal contributions describe recorded set-asides rather than an account balance.
- List/detail navigation uses the existing adaptive app shell; financial work remains in the existing models and repositories.

## Motion contract

The focal interaction remains a confirmed state change: a transaction reviewed, a goal contribution recorded, or a linked debt payment confirmed. Supporting motion preserves list position and shows progress changes. Progress springs match goals; list animations are keyed and interruptible. Debt and goal lists explicitly omit placement animation when disabled, and their progress snaps. Exact-money feedback uses the shared component's system duration-scale support. Existing milestone/payoff celebration rules in DESIGN.md remain authoritative.

## Verification

`MoneyScreensEvidenceTest` uses isolated demo repositories and captures five surfaces: Transactions, Goals, Goal detail, Debts, and Debt detail. It never reads the installed app's ledger. Demo dates are relative to the day of the run; compare captures made on the same day. `TransactionSearchSwipeTest` covers search, selection, swipe, and accessible deletion. `PaymentHistoryControlsTest` checks that debt linking retains review status. `ExactMoneyTest` checks interrupted updates without fabricated intermediate amounts.

Evidence and final check results are recorded in the session handoff and ignored `temp/` artifacts. Emulator captures cover compact and expanded widths, light/default text and dark/1.5 text. These pairings do not exhaust every theme, font scale, orientation, palette, or device posture.

Final results:

- Focused compact instrumentation: **9 passed**, including two evidence tests with action-layout assertions; `temp/money-final-phone-results/results.json`.
- Expanded evidence and action-layout assertions: **2 passed**; `temp/money-final-expanded-results/results.json`.
- Screenshots: 12 per geometry under `temp/money-final-phone/` and `temp/money-final-expanded/`, including a scrolled debt row capture.
- JVM tests: **643 reported, 3 skipped, 0 failures/errors** (34 app, 609 shared); `temp/gradle-checks.log`.
- Debug assembly and both Android lint tasks passed, including the final headline refinement; `temp/gradle-final.log`.
- Money guard passed for 190 production Kotlin files; all 68 tooling tests passed. Existing compiler/deprecation warnings remain in the build logs.

The Android 17 `notifly_fold` emulator supplied both geometries: its native 2076×2152 at 390dpi (about 852dp wide), then a 1080×2160 at 480dpi override (360dp wide). Original geometry, system font scale (1.0), and night mode were restored/retained before shutting down the emulator. Theme and font-scale variants are applied inside the isolated test composition. This tests screen content at each width, rather than a physical phone and tablet or the complete adaptive navigation shell.

## Verification limits and next checks

No physical device, live TalkBack traversal, frame-time profile, older Android release, iOS app, keyboard/IME editor pass, or physical folding test was performed. Error, empty, paused, overdue, reached, hidden-money, and archived states have source coverage through their existing components; the screenshot matrix does not render every state. Do not interpret the audit score as certification of these untested paths.

For release validation, run `$impeccable audit` with TalkBack and real hardware, then `$impeccable polish` only for concrete defects it finds.
