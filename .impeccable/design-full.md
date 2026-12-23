---
name: Notifly
description: A quiet violet ledger where every captured ping waits as an open ring until you check it.
colors:
  ube: "#7443E6"
  lilac: "#CBB6FF"
  halaya: "#3A1F66"
  halaya-deep: "#26134A"
  mist: "#E8DEFF"
  gata: "#F4F0F8"
  night: "#110D17"
  canvas: "#0A0810"
  plum: "#1A1422"
  plum-raised: "#221A2D"
  plum-high: "#2D2439"
  mute: "#A39AB6"
  dim: "#6F6683"
  line: "#3A2F4C"
  stone-violet: "#5F5675"
  error: "#BA1A1A"
  error-dark: "#FFB4AB"
typography:
  display:
    fontFamily: "Fraunces, Georgia, serif"
    letterSpacing: "-0.025em"
  headline:
    fontFamily: "Geist, system-ui, sans-serif"
    fontWeight: 600
    letterSpacing: "-0.035em"
    fontFeature: "tnum"
  title:
    fontFamily: "Geist, system-ui, sans-serif"
    fontWeight: 500
    letterSpacing: "-0.015em"
  body:
    fontFamily: "Geist, system-ui, sans-serif"
    fontWeight: 400
  label:
    fontFamily: "Geist, system-ui, sans-serif"
    fontWeight: 500
  stamp:
    fontFamily: "Geist Mono, ui-monospace, monospace"
    fontWeight: 500
    letterSpacing: "0.12em"
rounded:
  chip: "10dp"
  fab: "20dp"
  card: "24dp"
  hero: "28dp"
  full: "999dp"
spacing:
  xs: "4dp"
  sm: "8dp"
  md: "12dp"
  lg: "16dp"
  xl: "20dp"
  xxl: "24dp"
components:
  balance-hero:
    backgroundColor: "{colors.halaya}"
    textColor: "{colors.gata}"
    rounded: "{rounded.hero}"
    padding: "12dp 12dp 20dp 20dp"
  button-primary:
    backgroundColor: "{colors.lilac}"
    textColor: "{colors.halaya-deep}"
    rounded: "{rounded.full}"
    padding: "0 16dp"
  chip-selected:
    backgroundColor: "{colors.halaya}"
    textColor: "{colors.lilac}"
    rounded: "{rounded.chip}"
  transaction-row:
    backgroundColor: "{colors.night}"
    textColor: "{colors.gata}"
    typography: "{typography.title}"
  fab:
    backgroundColor: "{colors.lilac}"
    textColor: "{colors.halaya-deep}"
    rounded: "{rounded.fab}"
---

# Design System: Notifly

## Overview

**Creative North Star: "The Checked Receipt"**

Every notification becomes a slip that waits. It sits as an open ring, uncounted, until the user stamps it with a check. The whole system is built to make that single transition legible and satisfying: open ring to filled tick, pending line to headline balance. Everything else is quiet so the transition reads.

Ube is a violet-on-night world. The brand is dark-first: deep plum surfaces stepping up in small tonal increments, with Lilac as the one light in the room. The app follows the system light/dark setting by default; light theme is the same hues inverted onto Gata (a warm off-white), a first-class theme rather than a separate identity. Voice lives in Fraunces: italic serif on taglines and empty states against Geist everywhere else. Numbers are Geist with tabular figures, so money columns align and both pesos and centavos retain full contrast.

The system is Material 3 Expressive in structure (navigation bar, ListItem, Material buttons, snackbars) with the brand expressed through color roles, type, shape and motion, never through custom controls. Tone: calm, confident, private. It is not loud, glossy, or gamified.

**Key Characteristics:**
- Pending is an outlined ring; confirmed is a filled tick. This pair is the product's core semantic and never changes meaning.
- Tonal depth, flat at rest. Shadows are rare.
- Soft, rounded, tactile: pill buttons, 24dp cards, 10dp chips.
- Money is tabular, signed, and split: pesos and centavos at full contrast.
- Fraunces appears only as brand voice; it is never used for data.
- Four static palettes ship (Ube, Evergreen, Slate, Clay), alongside an optional Wallpaper palette on Android 12+. Ube is the identity and the only palette used on brand surfaces (launcher icon, splash, store art). The others are user themes: they must satisfy the same roles and pass `ColorContrastTest`, but nothing is specified against them.

## Colors

A single violet hue family on near-black plum, with one pale lilac light and no second accent hue.

The frontmatter and sidecar component examples describe Ube in dark theme unless a role explicitly says otherwise. Runtime colors come from `shared/src/commonMain/kotlin/ph/notifly/ui/theme/Color.kt`; light theme and the other palettes resolve the same Material roles rather than copying these swatches.

### Theme selection

Settings → Preferences → Look & feel opens a dedicated page with a synthetic transaction and budget preview, followed by a horizontal strip of named palette options: Ube, Evergreen, Slate, Clay, and Wallpaper. Available options show a circle divided into four quarter-circle swatches from primary, secondary, tertiary, and primaryContainer; the selected option has a check and a secondaryContainer tile. The selected palette stays visible, and option widths accommodate the current font scale. System / Light / Dark uses Material segmented buttons, falling back to labeled radio rows when the available width cannot fit them. Changes apply immediately and persist on-device; the default is Ube with System mode. The preview never reads or changes ledger data. Its cents use opaque onSurfaceVariant against the surfaceContainerHigh card, maintaining at least 4.5:1 text contrast in static and Wallpaper themes. Expanded layouts use the existing Settings detail pane. Both the top-bar arrow and system Back return to Settings.

Wallpaper uses the system dynamic color scheme on Android 12+, respecting the existing theme mode and updating when Android refreshes its wallpaper color resources. Its supporting text is "Uses your wallpaper colors". When unavailable, the Wallpaper option remains visible but disabled and the page explains "Wallpaper colors require Android 12"; a saved Wallpaper selection falls back to Ube and says "Requires Android 12 · Using Ube". Income uses primary, expense uses onSurface, and confirmed uses the primary/onPrimary pair; their containers and utilization indicators also resolve from the dynamic scheme. Category chart colors derive at runtime from the dynamic primary hue with the same two-band recipe as the generated palettes (`shared/src/commonMain/kotlin/ph/notifly/ui/theme/CategoryPalette.kt`), then blend toward onSurface only as needed to reach 3:1 contrast against surfaceContainerHigh and surfaceContainerHighest. Signed amounts, pending rings, confirmed checks, type, and shape retain their meaning. Wallpaper uses Ube launcher and splash assets; store art retains Ube. Do not assign fixed swatches to Wallpaper. Follow [Material 3 dynamic color guidance](https://m3.material.io/styles/color/dynamic/user-generated-source) and [Compose's platform implementation](https://developer.android.com/develop/ui/compose/designsystems/material3#dynamic-color-schemes).

### Primary
- **Ube** (#7443E6): Primary in light theme; the confirmed tick fill in both themes; brand mark swatch. Strong, saturated, used sparingly on a screen.
- **Lilac** (#CBB6FF): Primary in dark theme: filled buttons, FAB, income amounts, selected-state text, links. The one light in dark UI.
- **Halaya** (#3A1F66): Primary container in dark theme (balance hero, selected chip and nav pill); secondary container.
- **Halaya Deep** (#26134A): Text and icons on Lilac fills; on-primary-container in light.
- **Mist** (#E8DEFF): Primary container in light theme.

### Neutral
- **Night** (#110D17): Dark surface and background; also the expense amount color in light theme.
- **Canvas** (#0A0810): Lowest container in dark; the deepest well.
- **Plum** (#1A1422), **Plum Raised** (#221A2D), **Plum High** (#2D2439): Dark surface container steps; cards and trays climb this ladder instead of casting shadows.
- **Gata** (#F4F0F8): Light background and surface; on-surface text in dark.
- **Mute** (#A39AB6): Secondary text and icons in dark.
- **Dim** (#6F6683): Outline in dark; tertiary metadata. Money keeps the full-opacity foreground specified below.
- **Line** (#3A2F4C): Outline variant, dividers and chip borders in dark.
- **Stone Violet** (#5F5675): On-surface-variant in light.

### Semantic
- **Error** (#BA1A1A light / #FFB4AB dark): Material error roles only, for real failures. Expense is not error and is not red.

### Named Rules
**The Ring-and-Tick Rule.** Pending is always an outlined ring in the tertiary role; confirmed is always a filled circle in `accents.confirmed` with a check. Never express status by color alone; the words "Needs review" accompany the ring.

**The One Light Rule.** In Ube dark theme, Lilac is the only bright interface accent outside category charts. If a screen has more than a few Lilac moments, demote some to Gata or Mute. Other palettes resolve their own Material roles.

**The No-Red-Ink Rule.** Income is Lilac (dark) / Ube (light); expense is Gata (dark) / Night (light); both signed with + and −. Spending is not an alarm. Red is reserved for errors and destructive confirmation.

**The Roles-Only Rule.** All color comes from `MaterialTheme.colorScheme` or `MaterialTheme.accents`. No hex outside `shared/src/commonMain/kotlin/ph/notifly/ui/theme/Color.kt`.

**The Category Chart Exception.** Insights category charts may use the distinct categorical hues generated in `accents.categories`, including in Ube. Use the same category mapping for slices and legend meters across time windows, with visible slice gaps and text labels. Other Ube surfaces retain the single-hue rules.

The income-to-spending Sankey reserves green, blue, and purple category hues for income and left over; spending uses the remaining category hues. Its Available node is neutral, and legend markers match their nodes. Other category charts retain the shared category mapping.

**The Sixteen Slots Rule.** Every palette, Wallpaper included, has 16 category colors per mode in two lightness bands. The order puts the eight most distinct first, and neighboring slots differ in both hue and lightness, so small category sets look as clean as large ones. Each color meets 3:1 against the chart surfaces. Only a window with more than 16 categories reuses a color. Change the count or recipe in `tools/generate_colors.py`, never by hand in `Color.kt`.

## Typography

**Display Font:** Fraunces (Georgia fallback), regular and italic
**Body Font:** Geist (system sans fallback), regular / medium / semibold
**Label/Mono Font:** Geist Mono, medium

**Character:** Geist is a clean, slightly technical grotesque that makes numbers calm. Fraunces is the human voice: an italic serif that says "you do" and "checked." The contrast between them is the brand.

### Hierarchy
- **Display** (Fraunces, Material display scale, −0.025em): Brand lines only: onboarding statements and taglines ("Nothing counts until you do."). Not screen titles: "Welcome back" is Geist `headlineMedium`.
- **Voice** (`typography.voice`, Fraunces italic 26/32sp): Empty-state titles and single spoken lines.
- **Balance** (`typography.balance`, Geist SemiBold, −0.035em, tabular, from `headlineLarge`): The confirmed balance and insight totals. On the hero it auto-sizes 24sp to 44sp to fit on one line.
- **Headline** (Geist, Material scale): Screen titles and keypad digits.
- **Title** (Geist Medium, −0.015em): Row titles, amounts in lists.
- **Body** (Geist Regular): Descriptions, supporting text, explanations.
- **Label** (Geist Medium): Buttons, chips, nav labels.
- **Stamp** (Geist Mono Medium, +0.12em, uppercase): `labelSmall` only; receipt-style metadata and state tags.

### Named Rules
**The Tabular Money Rule.** Every peso amount uses `tabular()` (`tnum`) so columns line up. Centavos use the full-opacity theme foreground via `splitMoney`; reducing opacity made small amounts fail text contrast on hero and account surfaces. Exact values appear immediately, with a brief scale settle to acknowledge updates rather than a numeric count-up.

**The Voice-Not-Data Rule.** Fraunces never sets numbers, labels, controls, or screen headings. It is voice only: taglines and empty states.

## Layout

Single-column phone layout, 16dp side gutters, content in vertical stacks with 12dp to 16dp rhythm between groups. The Home hero uses asymmetric padding: 20dp start and bottom, 12dp top and end, reserving the trailing slot for the hide-amounts control.

Padding and gaps use the 4dp `Space` scale: `xs` 4, `sm` 8, `md` 12, `lg` 16, `xl` 20, `xxl` 24. Off-grid values (10, 14, 18, 22) are allowed only where they reproduce a measured brand-sheet value: tray insets, chip padding, hero padding. Component sizes (avatars, icons, touch targets) are sizes, not spacing, and stay literal dp. Edge-to-edge with window insets applied. Touch targets are 48dp minimum (confirm control is a 48dp box around a 22dp ring).

All new and modified lists must follow the [Material 3 list specification](https://m3.material.io/components/lists/specs) and the implementation and consistency rules in [MD3_LIST.md](docs/MD3_LIST.md). Transaction lists use Material `ListItem` with a 40dp leading avatar, title and supporting line, and trailing signed amount plus status mark. The headline balance sits above the review slip; pending is always its own line, never merged into the total. Compact navigation is the floating capsule described below; expanded windows use the navigation rail. Home supports independently scrolling panes, and Recent stacks amounts below text when its pane is narrower than 420dp.

Adaptive windows. The layout follows the window, not the device. Compact width keeps the single column and the floating capsule; expanded width (840dp and up) keeps the navigation rail and two-pane destinations — Home with Recent on the right, and Transactions, Bills, Settings and Debts as list with detail — each pane scrolling independently. When the window reports a separating hinge, standalone screens and overlays (onboarding, the choose-apps step, unlock, Year in review, the launch screen, budget-widget setup) take the largest hinge-free region of the window, two-pane destinations keep their panes whole rather than splitting a task, and PIN setup opens in the region of the screen or pane that opened it; with a vertical hinge (book posture) bottom sheets do the same, and with a horizontal hinge (tabletop) they stay in the region below it. Folding, unfolding, rotating, or process recreation resumes the same screen with the same unfinished work (the Drafts-Survive Rule). Hinge geometry is read from the window posture at runtime. The region math is covered by unit tests; the Android 17 foldable emulator reports its hinge when half opened, as book posture upright and as tabletop when the display rotation is locked to landscape; real hinges still need physical hardware.

### Named Rules
**The Largest-Region Rule.** One task lives in one hinge-free region: the largest one, ties decided top first, then leading. Separating folds and hinges split the window, including non-occluding folds and flat dual-screen hinges; non-separating creases leave it whole. Content and its actions stay together inside the region, keeping the existing gutters, width limits, and scrolling. Sheets and full-window dialogs open in their own window, so they follow the region of the screen or pane that opened them (`LocalFoldAnchor`), falling back to the largest region; celebrations follow the destinations' region beside the rail. Every bottom sheet uses `FoldAwareBottomSheet` rather than a bare `ModalBottomSheet`; it moves sheets sideways into their half, and under a horizontal hinge moves and caps the sheet's window-filling container so the sheet stays below the hinge; sheet bodies must scroll.

**The Drafts-Survive Rule.** Unfinished work — form drafts, linked-app selections, validation state, list selection, scroll position, the open tab and detail — survives folding, rotation, and Activity recreation, and nothing auto-saves to make it so. PIN digits are the exception: memory-only, cleared when the process recreates.

**The Short-Height Rule.** When a destination's available height drops below 400dp, its sticky save action moves into the top bar if the bar has an action slot; otherwise it stays in the footer. Actions never disappear. PIN setup and unlock scroll vertically at short heights instead of clipping.

## Elevation & Depth

Tonal layering, flat at rest. Depth is the climb from Canvas to Night to Plum to Plum Raised to Plum High in dark theme, and the matching surfaceContainer steps in light. The balance hero is a filled Halaya container, not a shadowed card. The FAB is the only element that takes a soft shadow. Dialogs and sheets use Material defaults. Visual mood comes from a faint halftone dot or noise grain on brand surfaces (onboarding, print), never on data screens.

### Named Rules
**The Flat-By-Default Rule.** Surfaces carry no shadow at rest. Raise a surface by stepping its container color, not by adding a shadow.

## Shapes

Rounded and friendly with a few distinct tiers: chips 10dp, FAB 20dp, cards 24dp, hero container 28dp (Material extra-large), buttons and nav pills fully round.

These map to `MaterialTheme.shapes`: `small` = chip (10), `medium` = card (24), `large` = FAB (20), `extraLarge` = hero (28, Material default). `large` is smaller than `medium` on purpose: Material's Card reads `medium` and the extended FAB reads `large`, so the scale follows the components, not size order. Corners are always continuous circular arcs; nothing is sharp, nothing is squircle-skewed. The brand mark is a stroked arch with round caps and a 50° check flick, and its geometry (round, single stroke) is the pattern for icons: Material Symbols, rounded, never hand-drawn and never `Icons.Default`.

## Components

### Buttons
- **Shape:** Pill (fully rounded).
- **Primary:** Lilac fill with Halaya Deep text in dark; Ube fill with Gata text in light. 16dp horizontal padding minimum.
- **Tonal / Text:** Plum High or secondary container fill; text buttons in Lilac. Material states and ripple apply.
- **FAB:** Home's Add transaction button opens the new entry directly; it has no menu. A fresh manual entry offers Bill, Debt, Savings goal, Mission and Note under **Add something else** in its top bar. Accounts, categories and budgets are added from Settings. Other feature FABs keep their single action.
- **New entry:** Type, amount (`typography.balance`, focused with the decimal keyboard), "What for?", account and category, then **More details**, which expands in place to date and time, debt, mission, favorites and source details. A value filled from history says so in words beside the field and is announced politely. Editing, duplicates, drafts, captures and payments keep the full form.
- **Choice groups:** Use connected Material toggle buttons for the existing single-choice selectors; wrap at narrow widths and preserve radio selection semantics.
- **Destructive actions:** Use error-role text and icons for delete, remove, unlink, reset, dismiss, and discard actions, including confirmation buttons. Filled destructive buttons use error/onError.
- **Undo:** An undoable action puts **Undo** in the top bar, or in the sheet header when a sheet is open, never in a snackbar over the content. It has no timer. Several actions show "Undo (n)" and are undone newest first. Leaving the screen, locking the app or making a change without Undo clears it. Single deletes with Undo skip the confirmation dialog; bulk deletes and anything without Undo keep it.
- **Snackbars:** Only messages without an action, or ones whose text says more than the change on screen. A new message replaces the current one at once.

### Chips
- **Style:** 10dp radius, 1dp Line border at rest; selected fills with Halaya and Lilac text, border removed.
- **State:** Transactions keeps All and Needs review visible beside one Filters entry with an active count. Type, reward, date, account, category and app choices share the existing filter sheets. "Hide interest & cashback" persists on the device across launches; the other filters reset with the screen.

### Cards / Containers
- **Corner Style:** 24dp (cards), 28dp (balance hero).
- **Background:** Surface container steps; hero uses primaryContainer.
- **Shadow Strategy:** None; see Elevation.
- **Internal Padding:** 18dp to 22dp.

### Inputs / Fields
- **Money:** All monetary inputs use `MoneyField`: ₱ prefix, live thousands commas, and two decimal places on blur. Store plain numeric text and parse exact `Long` centavos; retain each field’s zero and signed-value rules. Percentage fields remain percentages.
- **Style:** Material 3 defaults, themed through color roles. Validation rejects empty description (except transfers, which default to 'From → To') and non-positive amount with inline error text.

### Bug report
A quiet native Material 3 form opened from Settings: a pushed destination on compact windows and the Settings detail pane on expanded windows. Keep the form and its actions together in one hinge-free region, constrained to the existing form width.

- **Description:** A labeled, sentence-capitalized outlined multiline field that grows from four to eight lines, then scrolls internally. Place supporting guidance and a trailing character count against the 4,096-character limit together below the outline, separated by 4dp. Empty or whitespace-only descriptions show inline validation and move focus back to the field. Preserve drafts and validation when the window folds, rotates, or recreates.
- **Privacy:** A tonal surface-container panel explains what the user sends. Keep it readable in both themes, with the same 16dp gutters and vertical rhythm as the form. Reporting requires the existing crash-report setting; when unavailable or disabled, explain why and provide a route back to Settings.
- **Actions and state:** Use the existing sticky action surface for Send report, moving the action to the top bar below 400dp available height. Keyboard insets leave the action reachable. While sending, disable repeated submission and show a linear progress indicator. Delivery failures retain the description for retry; SDK acceptance shows the queued state with Done and does not claim server delivery.

### Validation Rule
- **Transactions is the reference.** On Save, show an error on each invalid field, style that field as invalid, then scroll to and focus the first invalid field. Account Details, category editing and budget allocation follow the same rule. Do not put form validation only in a snackbar or at the bottom of a long form.

### Read errors
- **Nothing on screen yet:** the screen's content becomes an empty state ("Couldn't load this") with a tonal "Try again" button. An empty ledger never shows this.
- **Data already on screen:** a full-width errorContainer banner (chip radius) sits above the data, reading "Couldn't refresh. What you see may be out of date." with a "Try again" text button. It is a polite live region, and the existing figures stay put.
- **Coverage:** Home, Stats, Transactions, Budgets, Bills, Debts, Year in review, category breakdowns, Notification log, Accounts, Categories, Assign accounts, and transaction, bill, debt, account and category editors use one of the two. New screens that observe stored data follow the same split.

### Navigation
- **Style:** On compact screens, a centered floating capsule overlays scrolling content: `primaryContainer` shell, 8dp inner inset, 48dp Material navigation items, and one sliding `primary` pill with `onPrimary` content. Only the active item's label expands horizontally. Motion settles in 280ms and becomes immediate when system animations are off. Keep bottom system insets, lift FABs and snackbars above the capsule, and reserve scroll-end clearance so final items remain reachable. Expanded screens retain the Material navigation rail. Contextual top app bar for selection: close X, count, actions, `surfaceVariant` container.
- **Icons:** Every destination uses an outlined icon when inactive and its filled variant when active, in both the bottom navigation bar and navigation rail. The two variants must have visibly different shapes; tint alone is insufficient.
- **Tabs:** Home, Stats, Transactions, Bills, Debts (Transactions sits in the middle). Settings is not a tab: a trailing gear (`SettingsAction`) sits on every tab's top bar and opens Settings as a pushed screen with a back arrow. The gear hides with the rest of the bar in selection mode.

### Stats

Stats opens on **This month**: confirmed cash flow from the first day through today, compared with the same elapsed portion of the preceding calendar month (capped at its end). Pay period, rolling windows and Custom remain available. Existing `insights` routes stay stable for widgets and notifications; the visible title and navigation label are Stats, with Material Symbols `insert_chart` (outlined when inactive, filled when active).

Rank the page by the monthly check-in: period controls and review exclusion notice; cash-flow summary; current-month budgets; Expenses/Income analysis (categories, daily trend, rolling-only pace, largest transactions); supplementary money flow; net position over time; today's account balances; Year in review. Pay-period context follows the summary when selected. Full-width section boundaries preserve this hierarchy in the adaptive grid. Budgets remain explicitly labeled as this month and visible in both analysis tabs, even when another date range is selected.

Reuse the existing cards, theme roles, exact money formatting, amount hiding and transaction rows. Keep category/account/budget names above their amounts so large text can wrap. Budget overruns use tertiary with explicit words. Daily charts provide Next/Previous bucket and Show average and peak accessibility actions; hidden amounts remain masked in the chart descriptions. The Net position card is a single-hue primary line over month-ends and today; it is solid where every item tracked today was tracked, dashed where fewer were, and starts at the first tracked date. It states its coverage in words ("Covers 4 of 5 accounts and debts"), never says net worth, compares change only across items tracked on both dates, and offers Next/Previous month actions plus an inline breakdown list. The account sheet shows the same month-end line for one account once two points are tracked.

**Fees and borrowing costs** opens from More stats on the span Stats shows. Date chips reuse the ledger's presets plus This year. A surfaceContainerHigh card gives the recorded total and says what it leaves out; below it, Transfer fees, Card charges and Other fees are list items that expand in place to their Transaction Rows, so every total can be checked against its sources. "Fee categories" names the marked categories and opens Categories. "Planned debt costs" is its own section with no total of its own: each unpaid debt's entered fee and interest, opening the debt. Under 420dp amounts stack beneath the supporting text. The category editor holds the switch, shown on and fixed for a sub-category whose parent is marked.

### Transactions

The ledger starts with Material search, then All, Needs review, and Filters. Expanded search shows recent searches or live matches; compact windows use the full-screen search surface and wider windows use docked search. Rows are the Transaction Row below; under 420dp the amount moves beneath the supporting text. Confirmation is a labeled 48dp action; long press opens contextual selection with count and bulk actions. Swipes and TalkBack custom actions offer the same operations, and deleting one transaction takes effect at once, with Undo in the top bar. Rows keep keyed placement; there is no entrance choreography.

With Needs review on, the list is the review queue: **Needs an answer · n** (drafts, unavailable accounts, duplicate groups) above **Ready to confirm · n**, date order inside each and no heading for an empty group. Eligible rows carry account and category assist chips under them that open the shared choice menu, save at once, stay in review and offer Undo; a draft with no account asks "Which account paid?" with up to two offered accounts and **More**. Chips never confirm. **Confirm all n** ends the Ready group from two rows and shows totals first. The add button is hidden here so it never covers the confirm rings. A confirmed row stays for 450ms, with its chips disabled, so its tick is seen; the save and Undo don't wait. When nothing at all waits for review and no other filter or search is on, the queue closes with the empty state "Every ping, checked." and one plain line; hidden interest or cashback still in review, loading and read errors never show it. Saved views sit at the top of the Filters sheet, leaving one row of filter chips. See `docs/REVIEW_QUEUE.md`.

Reference matches show **Duplicate** beside the unconfirmed ring. Opening a member of an unresolved reference group shows the existing transaction rows as a single-choice list, selected candidate facts and a sticky **Keep selected transaction** action. A destructive confirmation explains removal of the other records and their links. Confirmed matches keep their filled tick and count until the person explicitly resolves the group. Needs review includes duplicate rows; ordinary and bulk confirmation never choose a winner. See `docs/DUPLICATE_REVIEW.md`.

### Transaction Row (signature)
Avatar (40dp): the account's linked app icon, else the source app's icon, in the launcher's own shape, or a letter on a small-rounded `surfaceContainerHighest` tile; manual rows show the Notifly mark. It crossfades to a check-circle when selected. Title in Title style, supporting line "Category · via App · Needs review" (a transfer shows "From → To" in place of the category) with the review words in tertiary. Trailing: signed tabular amount (`accents.income` / `accents.expense`), then a 56dp column with the short date and, on review rows, the confirm status mark. Selected row tints primaryContainer at about 30% via `animateColorAsState`. Swipe actions via `SwipeToDismissBox` with `customActions`.

### Status Mark (signature)
Open ring (tertiary, 2dp stroke, 64% of box) when pending; filled `accents.confirmed` circle with an `accents.onConfirmed` check when confirmed (Ube and Gata in the Ube palette). Decorative; rows announce status in words.

**Stamping.** A real change from pending to confirmed while the mark is on screen closes the ring into the tick: the ring grows and its stroke thickens inward over 250ms (emphasized decelerate) while the check fades in; Undo runs it back. A mark that first appears confirmed, a recycled row, or a mark that now stands for another transaction stays still, and the mark only shows the tick once the save succeeded. With animations off it swaps at once.

### Home balance and review slip (signature)
Phone order: balance, sync attention, review slip, next bill, setup guide, accounts, Recent, Spendable, then the Missions, Goals and Notes carousel.

Halaya container with "Current balance" and an animated split-money headline. Pending money has its own "pending · not counted" line, which leaves out review rows on locked accounts just as the headline leaves out their balances.

Below it, a "Review" header with **See all N** (the Needs review filter) introduces one surfaceContainer card with a single pending transaction: open ring, title, "via Maya · Dec 23", signed amount, the queue's account and category chips, then **Later** and **Confirm**. Ready rows come first in queue order, then rows that need an answer. A draft with no open account asks for one and keeps Confirm disabled; a possible duplicate offers **Review duplicate** instead; a draft that already has an account offers **Open draft**. Tapping the body opens the editor. Later moves to the next slip for this session only, wraps, and is absent when there is one slip. Confirm offers Undo, which brings that slip back; the confirmed slip stays for 450ms to show its tick, with Confirm disabled; taps that land while it saves or just after the slip changes are ignored. The slip change fades, or swaps at once when animations are off. Detected bills get one segmented list line below the slip, only when their count is above zero. The section is hidden when nothing waits. Hiding amounts blurs the slip's amount and keeps its layout.

The next bill is a two-line list item (name, then the amount and when it is due) with a **Pay** button: a bill opens the pay sheet over Home, a debt or card opens its filled payment form.

Accounts are a segmented Material list, not a tile grid: icon, name, the amount under the name, status, and card utilization; the lock toggle, card mark or drag handle trails. The header carries the total, **All N** when more than four accounts exist, and Reorder; its actions wrap under the title at large text. Credit cards show confirmed debt as a percentage of an optional credit limit; hiding amounts also hides utilization. When the adaptive window supports two panes, Home uses equal preferred pane widths and independent scrolling, with Recent on the right. Hinge-aware scaffolding keeps content clear of separating folds.

### Debts
The Debts tab follows the Bills shape: a surface-container summary card ("You owe" or "Owed to you", exact split-money headline, its own "pending · not counted" line with an open ring, and the next payment), All / You owe / Owed to you filter chips that wrap when space is tight, then rows grouped by direction. A debt row is a 40dp initial avatar, name, a supporting line ("5 of 12 paid · Due in 4 days" or "Open balance"), and a thin `accents.confirmed` progress bar of confirmed money paid; the trailing amount is what is left. Below 420dp the remaining amount joins the supporting content so the name keeps its room; linked payment rows place their amount the same way and keep their independent overflow action. Overdue words use tertiary, never error red. Paid-off debts collapse under "Paid off (n)" and show a confirmed tick instead of an amount.

Debt detail opens with a primaryContainer hero (28dp): "Left to pay", "Left to collect" or "Left to bill" in `typography.balance`, pending line, progress, the paid or billed total ("Paid X of Y") and payoff state. The headline reuses Home's exact-money feedback and auto-sizing, capped at the balance type size. Progress uses the same low-stiffness spring as goals, or snaps when animations are off. Facts follow as label/value rows: the cost as entered (Borrowed, any in-total Fee, Interest or "None entered", Total to repay, then an upfront fee and "Total cost · with fee"), the schedule, and "Payments left · n" whose amounts add up exactly to what is left; then Record payment (filled) and Link existing (outlined), which stack at the same width and font-scale threshold as goal actions, then payment rows with the status mark and an unlink action, then the schedule with a ring or tick per installment. Linking never confirms a transaction; a payment in review reads "counts once confirmed". Card-billed plans explain billing and omit the payment actions.

**Compare payoff** is a "You owe" section-header text button, shown when a debt you owe has a full schedule. Its screen is a what-if that saves nothing: a one-line note, an optional "Extra each month" money field, Smallest balance first / Highest cost first segments when two or more debts qualify, a primaryContainer card (hero radius) with the debt-free month in headlineMedium SemiBold and how many months sooner, then a "Payoff order" list in debt-row shape (avatar, payoff month "· was" the current month, remaining amount stacking below 420dp) and a "Not included" list with each reason. Assumptions close the screen as short muted paragraphs; a debt ranked with no entered cost says so in tertiary.

**Review loan** (a shared loan image) uses the debt editor. An amount no printed total confirmed reads "Not checked against a printed total" in tertiary, with a **Matches image** text button below the field; on Save, each unconfirmed visible amount gets that inline error and focus, following the Validation Rule. A contradictory total is a tertiaryContainer note (chip radius) with the values as read, never error red. **View image** is a tonal button opening an edge-to-edge dialog: close action, "Loan image" title, the image fitted to width from its first line, with pinch, drag and double-tap zoom, and Zoom in, Zoom out and Reset zoom accessibility actions.

### Card statements
A card's account sheet adds a Statement section under its header, with Add statement as the section action (disabled, with a one-line reason, until the card has a statement day). The current statement is one tappable surfaceContainerHigh panel: "Still due" label, the exact amount in headlineSmall tabular, a status line ("Due Nov 25 · Minimum ₱710.00 met", "Paid · closed Nov 5", or "Overdue since …" in tertiary, never error red), then label/value facts: Closing balance, Paid since, Charged since, and Installments not billed yet when there are any. It replaces the Billed so far / Unbilled installments breakdown while it is current. When the ledger's debt is below what the statement implies, Charged since is hidden and a one-line note points to Adjust balance instead of showing a negative charge. Earlier statements are list items on surfaceContainerLow, like account history rows: "Closed Oct 5 2030", its outcome in words, and the closing balance trailing. The add/edit form is an AlertDialog like Adjust balance: closing date and due date as read-only fields with a date picker, Closing balance and Minimum due as `MoneyField`s, and Notifly's own estimate offered as supporting text with a Use estimate suggestion chip, never pre-filled. A statement draft from a notification opens the same form as Review statement: a line naming the card, app and day, the stated figures filled in, the missing ones blank, dates suggested from the card's days marked as such, and Confirm with a plain Dismiss draft (undoable). Its row in Bills and Bills review shows the card, app, due date and "Needs review" in tertiary, with the closing balance trailing or "Total not stated". Delete is error-role text in the dialog and always confirms. The upcoming-bills widget shows a current statement's amount still due on its due date, not the "owed" estimate.

### Review and setup flows

Review prompts open the filtered review queue. Transaction rows stack amounts at narrow widths, including the main ledger. Payment pickers keep ranked suggestions with an explicit route to search all eligible history; bill linking labels confirmation explicitly, while debt linking leaves review status unchanged. Bills totals and Calendar say that they exclude debt payments.

Skipping notification access for manual entry opens account creation with Home beneath it. Settings opens with a headerless status card (notification access, plus a "Notifications blocked" row only when posting is blocked), then Money (Accounts, Categories, Budgets, Pay schedule, Assign accounts), Capture (allowed apps, log, finance apps, OCR), Preferences, Privacy & security (PIN, biometrics, telemetry, privacy policy), Your data (import/export, backup and the Demo mode switch), and Help & about (Setup guide when relevant, Help, Report a bug, then Release notes, Open source licenses and a Version row showing only the version number). Accounts rows lead with a 40dp account icon, the same one Home uses. Capture distinguishes permission to read apps from transfer classification. Settings is at most one level deep: reminder and alert controls live on a Notifications page reached from one row whose subtitle reports real state (blocked, or how many of six types are on and the daily time); avoid single-row sections. Account setup offers explicit create, link existing and skip choices; the account editor controls each linked app's primary account. Budgets reads top-down: monthly cap with its allocation meter, then the optional planned income and shared groups (income sits inside that section), then categories. The cap, each fixed-limit group and each category show last calendar month's confirmed spending, counted like Stats, as supporting text; the hint disappears while amounts are hidden. Optional budget income and shared-group controls start collapsed when unused and reveal validation errors when needed. Pay schedule uses the shared sticky Save action.

### Setup guide
After onboarding, the Setup guide is a checklist of setup steps in six groups (Capture, Daily loop, Plan, Protect, Make it yours, Bring history). Each row is a `SettingsRow` with a leading Status Mark, the step name, and "To do", "Done" or "Skipped" in words before a one-line reason; the ring closes into a tick (the Status Mark stamp) when real state shows the step in use, never from a manual checkbox. Steps that only explain tick once read. Rows open the screen that sets the step up; review, screenshot capture, debts and backup first open a Material bottom sheet of at most three short paragraphs with one action. An overflow button offers "Not for me"; skipped steps leave the count and collapse under "Skipped (n)", and using the feature later still ticks them. The header states "n of N set up" with a thin `accents.confirmed` bar; when everything is done or skipped it becomes the voice line "Every ping, checked." No celebration burst.

Home shows a compact surfaceContainer card below the review slip and next bill ("Finish setting up", count and next step; tapping it opens the guide, with Skip guide and, early on, Look around first) until the guide is settled or skipped; Settings → Help & about keeps a Setup guide row with the count. "Look around with sample data" turns on demo mode: the guide drops its marks and skip controls, rows explain and link only to ledger screens shown with sample data, and a primaryContainer Home card opens the guide and offers "Done exploring, set up mine". Any way out of that demo returns to the guide. Guide state reads the person's own data even during the demo.

### Savings goals
Goals live behind a Home card (up to three in-progress goals, hidden when there are none), a card after the mission periods in the Home carousel (see Missions and notes), and **Add something else** on a new entry. Tapping a Home goal row opens a grouped [Material 3 Expressive menu](https://m3.material.io/components/menus/specs) anchored to the row: Open goal; Set aside and Take out; Edit and Pause/Resume reminders. Archive and Delete stay on the detail screen. Rows mirror debts: name, a plan line ("₱2,500 per payday · by Mar 15"), trailing percentage and a Material 3 linear progress indicator: primary active segment, contrasting tonal track, rounded ends, a 4dp gap and a stop marker. Widget goal bars use the same geometry and roles. Detail opens with a primaryContainer hero ("Set aside", split-money headline, "of ₱X", progress, plan line), then Set aside (filled) and Take out (outlined), facts, and history rows signed with `accents.income` / `accents.expense`. Overdue and paused states use banners with one recovery action; tertiary, never error red. Copy says "set aside", never "saved": goal progress is what the person recorded, not an account balance (ADR 0007). A goal takes one optional cover photo: a 16:9 banner on its detail screen and a 48dp rounded thumbnail on list rows, chosen with the system photo picker only. Two Savings goals home-screen widgets use the existing tonal container and progress treatment. Savings goal shows one chosen goal: name, plan line, percentage and bar, with its cover thumbnail and set-aside amount when space permits. At 160dp tall and above (220dp when font scale exceeds 1.15) it scales up (larger name, large percentage, full-width amount line); the cover is dropped below 160dp wide. Savings goals shows active goals with names, percentages, set-aside/target amounts and bars; visible rows adapt to height and font scale, with spare height shared between rows, and compact layouts with large text omit amounts. Both open Goals.

The Goals destination groups In progress, Reached, and optionally Archived. Stable goal keys preserve continuity when a goal changes groups; list placement and progress animate only when enabled. Detail actions become full-width stacked buttons when the available width is less than 360dp multiplied by font scale; otherwise they share a row. The exact headline uses the existing balance type size, shrinking down to 24sp when needed, so long amounts retain their centavos. History remains editable through its existing amount dialog and destructive confirmation. Facts add "Next set-aside" ("₱500.00 on Jan 15"; the date alone when amounts are hidden) and, once a goal has a withdrawal, lifetime "Total set aside" and "Total taken out". "Kept in" carries a bodySmall note that the account is a label only. The Set aside dialog's supporting text says no money moves and to record a transfer separately. Above the Goals list, a surfaceContainerHigh "Set aside by account" card totals set-asides across every goal, archived included, as Fact rows per account label ("No account named" last). It never shows or compares account balances, and its note says so; "allocation" is reserved for split purchase lines.

### Home-screen widgets

Widgets share Glance's `WidgetTheme`, `Frame` and system typography. Today's captures and Upcoming bills use surface/onSurface, like an inbox; Remaining budget, Savings goal, Savings goals and Missions use primaryContainer/onPrimaryContainer, like the app's planning cards. Keep this functional distinction across all palettes, including Wallpaper. Supporting text and every centavo on a primaryContainer are opaque onPrimaryContainer; hierarchy comes from type size and weight rather than alpha. Standard headings use 16sp Medium. Dense list widgets share 16dp side insets, 12dp top and 4dp bottom; summary and goal cards use 16dp insets, with smaller vertical insets in short strips.

Keep the legacy 40dp provider minimums so one-cell placement remains available. Bills, Budget and single Goal add a 64dp responsive layout rather than raising the provider minimum. Below 64dp they show one line: due state and name; signed remaining amount; or goal name and percentage. The richer strip restores the bill's second line or a progress bar. Private strips show only “Notifly · Open app to view”; taller private widgets keep the two-line generic presentation, with a one-line fallback at large text in short widgets. Both open Home and reveal no financial names, dates, counts, covers or progress. Monetary text fits the available width down to 12sp before offering “Open app”; never crop off centavos. The narrowest Goal layout wraps its name and retains percentage/progress instead of truncating a plan amount. Narrow Budget layouts retain the pending ring and words when its amount cannot fit.

List frames open their section when tapped outside a row, so headings do not depend on a 32dp target. Transaction and due rows retain their own routes and at least 48dp targets. Below 250dp wide or above 1.15 font scale, amounts stack beneath names; wide layouts retain the app/time metadata and trailing amounts. Captures still cap at five entries. Native checkboxes remain separate mission actions; completed missions say “Done” in words. Savings goals retain the existing height- and font-aware row counts (up to five), and the single goal keeps its cover when wide enough and its percentage as the expanded headline. Budget gains a title only from 170dp tall, and pending remains a separate ring-labeled line that never changes the remaining figure.

Budget and spending missions retain native determinate progress bars. Goal progress keeps its existing rounded bitmap masks, gap, stop marker and RTL handling; do not stretch that implementation into other widgets without verifying its geometry between Glance responsive widths. All six have synthetic static picker art for older launchers and generated previews on Android 15+. System fonts and pre-Android-12 square runtime corners remain accepted platform constraints (KI-021).

### Capture health
Settings > Capture > Capture health lists only verified state (notification access, listener connection, allowed apps, last capture, battery, Notifly alerts) as `SettingsRow`s with an icon and words; only a verified problem uses the error tint. A quiet log or a disconnected listener is context, never "capture failed". Manufacturer sleep lists cannot be read, so they appear as advice rows, not statuses.

### Missions and notes
Home shows one horizontal carousel below the setup card: Today, This week, This month, Goals and Notes. The carousel stays finite: the pinned Foundation pager has bounded pages, and wrapping would need duplicate pages or custom recentering and focus handling for a handful of cards. A period or Notes card appears only when it has something in it; with no missions or notes, a starter card offers Add mission and Add note, plus See all while ended one-offs remain so they stay reachable. One card is visible with the next peeking in by 24dp, an 8dp gap, and a centered page indicator (8dp primary dot for the current card, 6dp outlineVariant dots for the rest) that is hidden from TalkBack; the carousel itself announces "Today, card 1 of 5" and offers Next card / Previous card custom actions. The current card survives recreation by key and settles on the nearest card when one disappears. Every card is composed and stretched to the tallest card's natural height (measured with intrinsics, so the stretch never feeds back), so the dots and the sections below stay put while swiping and every card reads as the same size; each card's footer action row (Add mission, Add note, the starter's buttons) is held to its bottom edge, and content changes still use the content-size animation. Every card reuses the Goals card container (surfaceContainer, medium shape, 16dp padding, title with a supporting count, See all text button) and shows at most three rows.

Mission rows follow the Material list multi-action pattern: a mission ticked by hand leads with a Material checkbox (its own 48dp target, labeled with the title) and the row opens the editor; a tracking mission leads with a payments icon (a check when reached) and shows a supporting line ("Fuel · ₱500.00+ each · 1 in review" or "₱8,200.00 of ₱15,000.00 · Groceries"; the count and percentage live only in the trailing figure), the trailing figure ("2/5", "55%") and the goal progress bar. The status ring and tick stay reserved for review state; done missions are said in words and with onSurfaceVariant titles, never with the Status Mark. Transactions still in review are named apart and never move progress. Hidden amounts drop every peso figure but keep counts and percentages. An expense or transfer can be linked to one mission from the transaction editor's Mission choice field (after category/Debt for expenses or the fee for transfers, labeled "title · period", read-only views list it as a Mission fact), or from Attach existing transaction in mission details. Transfers require an explicit link, count their principal once without fees, and remain outside spending and budgets. Use Tick off, Count transactions and Amount total labels. A tick-off mission completed by a linked expense or transfer says "Done by a linked transaction" and its checkbox is disabled; in the widget a tap opens the app instead of adding a hand tick.

Missions & notes is a pushed screen with Missions and Notes tabs. Missions groups Today, This week and This month (weeks start Monday), each with an add action and "n of m done", open items before done ones; one-offs whose period passed collapse under "Show ended (n)". Notes list pinned first, then most recently edited, with a pin toggle. Both editors follow the sticky Save action, inline validation and draft rules; Delete sits below the form with a confirmation and an Undo snackbar. The Missions widget uses the primaryContainer frame of the goal widgets: a title with "n open", period headings with counts, launcher-native checkboxes for hand-ticked missions and a 4dp bar for spending ones.

Mission links can be managed from Transactions selection mode: the overflow menu offers **Add to mission** and **Remove from mission**. Add opens a Mission choice field showing current missions as “title · period”. Only eligible expenses and transfers in the period, above any minimum, without another link and not already counted by that mission are added; skipped rows are reported as “M unchanged”. Remove clears selected links, including links to deleted missions. Both actions offer Undo.

Mission details offer **Remove from mission** on explicitly linked Counted and In review rows, with Undo. Automatically matched rows have no remove action; edit the mission's category or account to change their scope. The transaction editor can also change or remove a link.

**The Mission Feedback Rule.** The assignment dialog separates the eligible transaction count (titleMedium), skipped-row explanation and confirmation reminder (onSurfaceVariant body text). Keep its content scrollable and its actions available at large text sizes. Adding a pending transaction leaves it in review. Removal controls use the error role, retain accessible action labels and Material disabled states, and offer Undo through the existing snackbar. Detail rows reuse TransactionRow's narrow-width amount stacking rather than introducing another row layout.

### Backup and restore
While backup or restore is busy, disable both actions and show the Material 3 Expressive morphing LoadingIndicator (48dp bounds, 38dp shape, primary). Keep the accessible working description.

**The Backup Age Rule.** The Back up all data row leads its supporting text with the age of the last verified backup ("Last backup 12 days ago.") or "No backup yet." once any transaction exists. After 30 days the text turns to the error role, says what to do, and gains a trailing info icon; the state is never color-only. Unverified saves are failures, never "unverified backups".

**The Weekly Backup Rule.** Weekly backup is a switch row under Back up all data; "Change backup folder or password" appears only while it is on. The switch turns on only after a first backup verifies. A failed or late backup keeps the switch on and replaces the supporting text with the reason and the fix in the error role, with an info icon beside the switch.

**The Restore Preview Rule.** Restore asks for the file and password first, then shows one "Replace all data?" dialog: Backup file and This device, each with transaction and account counts and a last-added date, never amounts. Warnings appear only when true (backup older than the device, server uploads will pause) as error-role text with an icon. "Replace all data" uses the error role; Cancel changes nothing. Keep the content scrollable at large text sizes.

### Year in review

Preserve the full-screen, user-paced story. Lead with a cover and small-win cards, then existing cash-flow details, three manageable next steps, and the closing receipt. Wins acknowledge confirmed linked debt payments, completed recorded months within today's monthly limit, positive recorded cash flow, and the act of confirming. Never infer savings from missing transactions or present current budget settings as historical targets. Year-to-date payment comparisons stop at the same calendar date in the preceding year.

Cards use Material surface roles and a brief settling check mark tied to the slide entrance; no loops or autoplay, except the one-shot celebration burst on the Goals and Paid-off slides (see Celebration moments). Goals reached and debts paid off that year also become wins; a debt covered only by its opening "already paid" amount has no payoff date and is left out. Respect the existing animations setting. Previous / Next / Done buttons complement swipes and accessible actions. Slides scroll at large font sizes, constrain reading width on expanded windows, and leave room for navigation. Mask win amounts and supporting financial details with the existing hide-amounts behavior. Recommendations stay gentle and actionable, with a route to Budgets.

### Motion
Material motion patterns with the system's remove-animations setting honored. Brand movements are restrained: a pending ring breathes gently, a tick appears only after confirmation, slips settle into the tray with a soft bounce. Never decorative loops on data screens.

**Confirm haptic.** One `HapticFeedbackType.Confirm` per successful confirm by the person (ring, swipe, slip, editor save, assign and confirm, and once for Confirm all). A refused or failed confirm, sync, import and background changes give none. It stays when animations are off. A confirm that also sets off a celebration vibrates once.

**Celebration moments** are the one deliberate exception to restraint, and only at these moments: a savings goal reached, a debt you owe paid off (full burst, a Confirm haptic and a "You did it" sheet), goal milestones at 25/50/75% and a debt owed to you paid back (a small sparkle with a snackbar), and the Year in review Goals and Paid-off slides when they hold a win. The burst is drawn on a Compose Canvas in `colorScheme` and `accents` roles, plays once per moment for about a second, never loops, never replays on recomposition, and is skipped entirely when animations are off (the sheet still shows). Celebrations fire on a change of state wherever it happens; the first state seen after launch, restores and bulk edits that change more than three things at once stay silent. Nothing else may borrow this treatment.

### Copy
- **Spelling:** American English in UI copy, docs, comments and new identifiers: `color`, `-ize`, `labeled`, `center`, `license`. Keep `cancelled`, which matches coroutine and tool status names. Leave third-party text, package names and parser keywords as written.
- **Case:** Sentence case for titles, labels and buttons ("Current balance", "Assign account"). Destination names keep their capital: Stats, Missions & notes, Look & feel.
- **Tone:** Plain and direct. No "please", no exclamation marks, no apology. An error says what happened, then what to do, usually "Try again."
- **One name per thing:** Stats (not Insights), mission (not to-do), duplicate (not matching reference group), "set aside" for goals (not saved), "in review" for unconfirmed transactions, "Biweekly" (not every 2 weeks or fortnight).
- **Dialogs:** Say what the action does to the selection, then what is skipped. Use the words on screen, not model terms such as occurrence, row or batch.

## Do's and Don'ts

### Do:
- **Do** show pending as its own line under the confirmed balance, labeled "not counted".
- **Do** set all money with tabular figures and fully opaque centavos.
- **Do** step container tones for depth instead of adding shadows.
- **Do** pair every status ring or tick with words.
- **Do** use Material Symbols from `composeResources/drawable/symbol_*.xml`.
- **Do** keep Fraunces for brand voice and Geist for everything functional.

### Don't:
- **Don't** color expenses red or income green; use `accents.income` / `accents.expense`, signed with + and −.
- **Don't** use hex outside `shared/src/commonMain/kotlin/ph/notifly/ui/theme/Color.kt`, and don't use `Color.Gray` or `Color.White`.
- **Don't** let a pending item move the headline balance or share its line.
- **Don't** introduce a second accent hue in Ube; the system has one light.
- **Don't** use Fraunces for numbers, labels, or buttons.
- **Don't** wrap an iOS-style control or custom switch/dialog in Material clothing.
