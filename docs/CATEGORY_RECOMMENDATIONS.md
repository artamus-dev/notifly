# Category recommendations

Category choices are counted locally by stable category ID in the existing preferences DataStore. They are excluded from backup and sync. No Room migration or network inference is involved. Missing/deleted IDs do not create picker options; each caller supplies its existing type and archival filtering. Renaming a category retains its counter.

Pickers sort siblings by descending explicit-choice count, then lowercase name, exact name and ID. Parents remain beside their children; missing parents leave children at the top level. Empty history falls back to alphabetical order. Existing archived/current values remain editable under the callers' existing rules but are not introduced as new suggestions.

`CategoryField` retains its value callback and adds optional category ID and parent mappings. It only renders ordering and an optional suggestion; it never writes history. The suggestion is the single most-chosen eligible category and is hidden while it is already the value, so accepting it never promotes a runner-up. The shared `CategorySuggestion` action uses the generated `auto_awesome` Material Symbol and readable `Suggested: …` text. Tapping it selects a draft value; it never saves automatically. Curated app suggestions use the same action.

Transaction and bill callers use `chooseCategory` to distinguish explicit selection from loading, suggestions and unrelated edits. Successful saves increment once for the final explicit selection; cancelling or failing validation does not. Bulk apply increments once per accepted operation, not once per affected row. App mappings increment when an explicit save changes the mapping. Planner filters and parent-category configuration use ranked choices but do not train transaction category history. Demo navigation passes no category-history preferences and renders empty history, so demo activity cannot train or reveal the real user's ranking.

For later bulk-review work: retain `TransactionsModel.changeCategory` validation and atomic update, including mixed transaction types, transfer exclusion, archived categories, deduplicated row IDs and unchanged review statuses. Category ranking changes display order only. `CategoryField` callbacks still carry plain names; bulk saves resolve to category IDs before applying.

Focused checks: `CategoryRecommendationsTest`, `AppPreferencesTest.categoryChoiceCountsSurviveRecreationAndStayOutOfBackup`, `EditorAtomicSaveTest.categoryHistoryOnlyLearnsAcceptedExplicitEdits`, and device `CategorySuggestionsTest` (light and dark with 1.5 text scale). Device tests require an explicitly allocated exclusive emulator.

## Merchant rules

A merchant rule prefills a category for new captures from one merchant (see `GLOSSARY.md`). Rules live in the `merchant_rules` Room table, travel with encrypted local backups and are not synced ([ADR 0007](adr/0007-merchant-rules-backed-up-not-synced.md)). The pure logic is in `domain/model/MerchantRule.kt`.

- **Key:** `merchantKey(title)` folds case, collapses whitespace and trims edge punctuation; digits stay. Blank titles and capture fallback titles (`Payment from …`) have no key. Rules apply to expenses and income, never transfers.
- **Learning:** `TransactionDao.saveLocally` calls `learnMerchant` when a row becomes confirmed, or a confirmed row's category or title changes; imports and other edits don't train. Two confirmations in a row with one category settle a learned exact rule. A different category, or Other, pauses it until two confirmations agree again. Hand-set and off rules never change by themselves, and an off learned rule blocks relearning. Single confirmations stay hidden candidates (`MerchantRule.visible`).
- **Precedence:** `matchFor` prefers hand-set rules, then the longest pattern, then exact over contains; equally specific hand-set rules with different categories conflict and prefill nothing. A rule whose category is archived or deleted is inert. A matching rule beats the app category.
- **Where it applies:** the capture insert in `RawCaptureDao` and draft loading in `EditorModel`, which shows "From your rule for …" while the rule's category is selected. Confirmed transactions never change; "Apply to N in review" updates matching in-review rows only when the person asks.
- **Accounts:** a hand-set rule can also name an account for captures from one app (`accountId` with `sourceApp`). `accountFor` picks it like `matchFor`; disagreeing rules name none. At the capture insert it beats capture's own guess, and turns an unassigned draft into a row in review, unless the notification prints a last four that belongs to a different account. It is inert while the account is archived, deleted or unlinked from the app. Learned rules never name an account.
- **Ties:** when history used two or more peso accounts equally for an app and title (`historyLeaders`), the editor lists them first under Suggested with "Used Maya and BPI equally. Pick one." (or "Used several accounts equally. Pick one.") and preselects nothing.
- **Demo:** demo mode uses an empty in-memory rule list and never trains.

Focused checks: `MerchantRuleTest`, `AccountPickerTest`, `MerchantRulePersistenceTest`, `DemoMerchantRulesTest`, `MigrationTest`; on a device, `MerchantRuleAccountUiTest`.
