# Missions branch UI audit

Scope: `feat/mission-transaction-assignment` against local `master`, including the staged work present at session start. Reviewed the Missions rename, Home carousel and entry points, mission editor/detail, transaction editor and bulk assignment, and Android widget labels/previews. This is an Operate-mode refinement of the existing Ube Material 3 system.

## Platform conformance

Source verdict: native Material Compose/Glance patterns are preserved. No replacement navigation, icons, palette, money formatting or controls were introduced. Runtime evidence is partial; this is not a release certification.

## Health score

Provisional source scores after polish: accessibility 3/4, performance 3/4, theming 4/4, platform conformance 4/4, adaptivity 3/4; total 17/20 (Good). Runtime TalkBack, frame timing and the complete dialog/theme/window matrix are unverified, preventing an Excellent rating.

## Findings and resolution

Three P2 findings; no verified P0/P1 findings in the inspected changes.

1. **Removal styling drift** — `PlannerScreens.kt` mission detail unlink icon and `Screens.kt` selection overflow. Removing links used ordinary action colors, contrary to DESIGN.md's destructive-action rule. Both now use the error role; the menu retains Material disabled styling, and row accessibility actions and Undo remain available. Resolved with `$impeccable polish`.
2. **Dense assignment feedback** — `Screens.kt`, Add to mission dialog. Eligible count, skipped reasons and pending-status explanation were concatenated into one paragraph, making the consequence harder to scan. Separated into a titleMedium count and supporting paragraphs, retaining exact eligibility rules and scrollable dialog content. Resolved with `$impeccable polish`.
3. **Stale picker artwork** — `widget_preview_planner.png` still said To-dos. Regenerated from the existing synthetic native RemoteViews fixture; updated its individual provenance entry in `docs/design/widget-previews.json`. Resolved with `$impeccable polish`.

## Patterns to retain

Reuse ChoiceField for assignment, TransactionRow for exact-money layout and narrow-width stacking, existing contextual selection controls and snackbar Undo. Counted and In review remain distinct. Pending links never confirm transactions. Automatically matched rows explain why they count and have no misleading remove control. Lists retain lazy rendering/stable keys; bulk mission computation runs on the existing compute dispatcher. Theme roles and Material Symbols remain the source of visual styling. No dependencies or money calculations changed in this polish.

Durable guidance is merged into DESIGN.md's Missions section and `.impeccable/design.json`; existing tokens and unrelated documentation are preserved.

## Evidence and limits

- Money guard passed (205 production Kotlin files).
- Native `GoalWidgetPreviewTest#capturePickerPreviews`: 1 test passed on owned Android 17/API 37 emulator-5580. Captures cover all six widgets in light/dark at 1.0/1.3 font scale, including narrow/compact/phone/tablet content bounds. Inspected Missions phone/light, narrow/dark/large-text and tablet/dark/large-text images. A short list viewport may show a partial scrollable row; the fixture checks text inside each row for clipping.
- Synthetic evidence and full logs are under ignored `temp/impeccable-*`. Existing `temp/missions-removed.png` was inspected as incumbent evidence; it is an earlier light-theme capture, not proof of this session's final build.
- Final Gradle build passed: shared/app debug unit tests, debug APK assembly, app/shared debug lint. 784 tests reported, 3 skipped, 0 failures/errors. Focused UI results are recorded in the session handoff and progress file.
- First focused UI run executed 38 tests but was rejected by the runner after Android UiAutomation registration/connection failures; this is not a passing UI run. The bounded retry after closing this session's device automation passed all 38 tests: TodoDetailTest 7, HomeCarouselTest 12, LedgerControlsTest 19. Evidence is under `temp/impeccable-ui-retry/`.
- Live TalkBack, physical-device performance, launcher resize gestures, older Android and full manual add/remove/Undo matrix across themes/window sizes remain unverified. Widget content bounds do not prove tablet app navigation. Robolectric warns that API 36/37 require Java 21; this project run uses JDK 17 and its configured unit-test SDK.

No further visual expansion is proposed.
