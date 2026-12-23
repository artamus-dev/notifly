# Material 3 lists

## Required design standard

Every new or modified list must follow the [Material 3 list specification](https://m3.material.io/components/lists/specs), including its anatomy, layout, spacing, typography, theme roles, interaction states, and accessibility requirements. Read the current spec before implementing or reviewing a list. Use its Expressive guidance for new designs, consistent with Notifly's Material 3 Expressive design system; preserve an existing baseline variant only where appropriate to the same surface.

- Reuse the closest existing Material list implementation. Settings and ledger management screens use `SettingsRow` / `SettingsGroup`; transaction lists use `TransactionRow`. Keep equivalent rows consistent across Accounts, Categories, Assign accounts, and Settings. Correct a shared component when it conflicts with the spec rather than copying its mismatch into another screen.
- Use the Material list component's leading, content, and trailing slots. Keep content the widest slot and optional elements relevant to the task. Secondary actions belong in a spec-supported multi-action layout; a separate action footer requires a deliberate card composition and must not be presented as a standard list item.
- Choose the list's interaction mode explicitly: single-action, multi-action, single-select, or multi-select. Keep primary navigation and secondary actions independent. Apply the bulk-action pattern below only when the list supports bulk actions.
- Use Material component defaults for measurements and states, styled through the project's theme. Apply segmented shapes and spacing consistently within each list. Allow rows to grow for long text and font scaling while preserving the spec's alignment and padding.
- Provide at least 48dp by 48dp targets, meaningful action labels, and predictable TalkBack focus order. Custom slots must preserve list semantics and interaction behavior. Follow the destructive-action rule below.
- Verify light and dark themes, long titles, large text, and compact and expanded layouts. Check row spacing, shape, typography, slot alignment, primary/secondary actions, and accessibility against the spec before calling the list conformant.

Existing shared components are reusable candidates, not proof of spec compliance. Document any remaining deviation explicitly; visual consistency and passing interaction tests alone do not establish compliance.

## Bulk actions

`TransactionsScreen` and `TransactionRow` (`ui/Screens.kt`) are the reference implementation. Reuse them; a new list with bulk actions follows the same contract:

- **Enter selection:** long-press a row. While selecting, a tap toggles the row instead of opening it.
- **Contextual top bar:** replaces the screen's bar with a close X, the selected count and the bulk actions, on a `surfaceVariant` container. Close clears the selection.
- **Selected row:** tints `primaryContainer` at about 30% through `animateColorAsState`, and its avatar crossfades to `symbol_check_circle`.
- **Swipe actions:** `SwipeToDismissBox`, with the same operations offered as `customActions` so TalkBack users are not limited to gestures.
- **State:** keep the selected IDs in `rememberSaveable` so selection survives recreation, and drop IDs whose rows disappear.
- **Destructive actions:** deleting or dismissing one item takes effect at once and offers Undo in the top bar, from a tap, a swipe or an accessibility action alike. Confirm first for bulk deletes, for anything without Undo, and when unsaved edits would be lost too.

Colors come from `MaterialTheme`; icons are generated Material Symbols (see [MD_ICONS.md](MD_ICONS.md)).
