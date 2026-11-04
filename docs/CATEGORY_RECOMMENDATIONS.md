# Category recommendations

Category choices are counted locally by stable category ID in the existing preferences DataStore. They are excluded from backup and sync. No Room migration or network inference is involved. Missing/deleted IDs do not create picker options; each caller supplies its existing type and archival filtering. Renaming a category retains its counter.

Pickers sort siblings by descending explicit-choice count, then lowercase name, exact name and ID. Parents remain beside their children; missing parents leave children at the top level. Empty history falls back to alphabetical order. Existing archived/current values remain editable under the callers' existing rules but are not introduced as new suggestions.

`CategoryField` retains its value callback and adds optional category ID and parent mappings. It only renders ordering and an optional suggestion; it never writes history. The shared `CategorySuggestion` action uses the generated `auto_awesome` Material Symbol and readable `Suggested: …` text. Tapping it selects a draft value; it never saves automatically. Curated app suggestions use the same action.

Transaction and bill callers use `chooseCategory` to distinguish explicit selection from loading, suggestions and unrelated edits. Successful saves increment once for the final explicit selection; cancelling or failing validation does not. Bulk apply increments once per accepted operation, not once per affected row. App mappings increment when an explicit save changes the mapping. Planner filters and parent-category configuration use ranked choices but do not train transaction category history. Demo navigation passes no category-history preferences and renders empty history, so demo activity cannot train or reveal the real user's ranking.

For later bulk-review work: retain `TransactionsModel.changeCategory` validation and atomic update, including mixed transaction types, transfer exclusion, archived categories, deduplicated row IDs and unchanged review statuses. Category ranking changes display order only. `CategoryField` callbacks still carry plain names; bulk saves resolve to category IDs before applying.

Focused checks: `CategoryRecommendationsTest`, `AppPreferencesTest.categoryChoiceCountsSurviveRecreationAndStayOutOfBackup`, `EditorAtomicSaveTest.categoryHistoryOnlyLearnsAcceptedExplicitEdits`, and device `CategorySuggestionsTest` (light and dark with 1.5 text scale). Device tests require an explicitly allocated exclusive emulator.
