# Stats design audit

## Intent and settled decisions

This is a native Material 3 refinement for a quick monthly check-in, preserving Notifly's theme, type, controls and every existing component. The user chose a calendar-month default and retaining all components. Operate mode: layout variance 3, motion 2, density 5. Marketing-page typography, glass effects, decorative images and bespoke navigation do not apply.

The hierarchy answers: What came in and went out? Am I within my monthly budget? Where did the money go? Detailed flow, current accounts and annual reflection follow those questions. Existing cards and TransactionRow provide the required content; only the calendar-month WindowInsights selection was missing. No dependency or financial-storage change is needed.

## Reading order

1. Period controls, starting with This month, then any review-exclusion notice.
2. Net cash flow, income and spending; pay-period context when selected.
3. This month's overall, category and group budgets.
4. Expenses/Income analysis: category distribution, daily trend, rolling-window pace, largest transactions.
5. More stats: period money-flow chart, today's account balances, Year in review.

The initial month window runs from the first through today. Its comparison starts on the first of the previous month and ends after the same number of days, capped at that month's end. Pending rows, future rows and transfer principal retain their existing exclusion rules. Budgets always describe the current calendar month; account balances describe today. Their labels stay explicit when the selected period changes. Net cash flow is recorded income minus spending, not an account balance or a claim of savings.

Stats replaces both visible Insights labels and uses generated outlined/filled Material Symbols bar_chart resources. Internal insights routes remain compatible with existing deep links, widgets and notification taps. All previous range choices and category/editor/year navigation remain available.

## Critique and native audit

The initial design critique and technical audit ran independently in two read-only agents. Both were source-based: no prior Insights screenshot fixtures were available. The old hierarchy put the large Sankey, current accounts and Year in review before the primary Expenses/Income controls, while current-month budgets appeared last and only in Expenses. This mixed selected-period, current-state and annual content at equal priority.

The implementation addresses these hierarchy findings with full-width section boundaries, a leading cash-flow summary, budgets before analysis and supplementary content last. It retains native Material controls, lazy adaptive rendering, previous-period explanations, confirmed-only semantics, amount hiding and transaction drill-through.

The source audit also identified pointer-only daily-bar selection and competing name/amount rows at large font scales. Daily charts now expose next/previous bucket and summary accessibility actions. Category, account and category-budget rows stack names above amounts; overall budget totals can wrap. Budget overrun styling uses tertiary rather than error red, paired with explicit text. Donut totals sit below the ring so full centavos fit at large font sizes. Initial loading has an indicator, and read failures retain the existing retry behavior.

Automated web detectors and browser overlays do not apply to this native Compose surface. No web performance score is claimed. Runtime profiling, physical-device TalkBack operation, older Android versions and iOS are outside this verification.

## Verification contract

InsightsTest covers month-to-date inclusion, exclusion of pending/future rows, prior-month comparison, leap-month capping, year rollover, first-day and empty data. StatsControlsTest uses an in-memory synthetic ledger, checks the month default, retained ranges, budgets on Income, category/income analysis and chart accessibility actions, and captures phone/tablet layouts in both themes at 1.5 font scale. NavigationRefinementsTest covers Stats selection and minimum navigation targets.

Run results and synthetic captures belong under ignored temp/, while the session's exact verified status belongs in its Git-metadata handoff. No real ledger data is used in test fixtures or captures.

## Verified result (2026-10-21)

- Final JDK 17 wrapper run passed shared/app unit tests, app assembleDebug and both lintDebug targets. JVM results: 587 tests, 3 skipped, zero failures/errors. Lint: zero errors, 8 shared warnings and 23 app warnings in existing areas.
- All 67 Python tooling tests and the production money guard passed.
- Focused Android instrumentation: 4 StatsControlsTest cases, 1 navigation touch-target/selection case, 1 generated-symbol rendering case; all 6 passed on Android 17 emulator-5556. Stats rendered at 360dp and 840dp widths, in light and dark themes, at 1.5 font scale. These are size-class fixtures on one emulator, not physical phone/tablet verification.
- Two bounded screenshot inspection rounds used synthetic data. The first exposed clipped donut centavos; the final layout moves the exact total below the ring and its TextLayoutResult regression assertion reports no visual overflow. Twelve final overview/category/supplementary captures and runner metadata are under temp/stats-evidence/stats-evidence/ and temp/stats-checks/.
- The final source design pass found an orphan supplementary heading on empty ledgers; its visibility now follows available content. No other material regression was reported in the approved ranking, default, labels or icon.
- Physical-device TalkBack, older Android releases, iOS and performance profiling were not checked. The pre-existing .impeccable/design.json sidecar remains stale; DESIGN.md and this surface record describe the current implementation.
