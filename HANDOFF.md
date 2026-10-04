# HANDOFF — M3 navigation rail, badges, search bar, app bars

Branch: `t3code/6329299c` (worktree `C:\Users\kryoware\.t3\worktrees\notifly\t3code-6329299c`), base `master` @ c82a8bf. Uncommitted. Never stage this file.

## Decisions (user)
- Rail: medium+ only, M3 Expressive WideNavigationRail with menu toggle collapsed ⇄ expanded; phones keep floating bar.
- Home badge: unassigned drafts count, dot when notification access off. Transactions: NEEDS_REVIEW count. Bills: overdue + detected.
- App bars: user wants to SEE flexible bars → MediumFlexibleTopAppBar on Bills, Insights, Settings (subtitle "Demo" in demo).

## Done
- `NotiflyApp.kt`: NavigationSuiteScaffold → explicit `WideNavigationRail` (animated toggle, extended FAB when expanded) + badges on rail & bar (`NavAttention`/`NavBadge`, tertiary colour, 999+ cap, TalkBack description).
- `Bill.kt`: `billsNeedingAttention()` + test in `BillsTest`.
- `ScreenModels.kt`: `localToday()` now internal.
- `Screens.kt`: Transactions → `AppBarWithSearch` + `ExpandedFullScreenSearchBar` (compact) / `ExpandedDockedSearchBar` (medium+). AllowList → `SearchBar` + `ExpandedDockedSearchBar` suggestions.
- `AppDestination(flexible, subtitle)`; Bills top bar → MediumFlexibleTopAppBar.
- Icons `symbol_menu`, `symbol_menu_open` via `tools/download_symbols.py`.
- ChoiceField (LedgerScreens) left alone: filterable dropdown, not search.

## Verified
- `:shared:compileDebugKotlinAndroid`, `:shared:compileCommonMainKotlinMetadata`, `:shared:testDebugUnitTest`, `:app:assembleDebug`, `:shared:compileDebugAndroidTestKotlinAndroid` all green.

## Visual (emulator-5558 notifly_fold, debug build; no `dev` build type exists)
- Unfolded rail, toggle, FAB, Home dot badge OK. Phone full-screen search seam fix rebuilt, not re-screenshotted.
- Use `MSYS_NO_PATHCONV=1` for adb paths, `screencap -d <id>` for multi-display.

## Remaining
1. Self-review diff vs master; codex-review skill; fix findings. No commit/push unless user asks.

## Resume
```
cd C:\Users\kryoware\.t3\worktrees\notifly\t3code-6329299c
./gradlew :app:assembleDebug
"$LOCALAPPDATA/Android/Sdk/emulator/emulator" -avd notifly_fold -no-snapshot-save &
adb -s <serial> install -r app/build/outputs/apk/debug/app-debug.apk
```
