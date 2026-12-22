# Explicit sync conflict resolution

On the self-hosted track, [ADR 0017](0017-bidirectional-self-hosted-sync-contract.md) keeps this phone's version in totals until resolution instead of the last agreed version.

Concurrent edits to the same transaction preserve both versions and require the owner to choose; retain the last agreed version in totals until resolution. An edit concurrent with a deletion also requires explicit resolution. This avoids silently discarding financial changes, accepting that the owner must sometimes reconcile disagreements.

A joining device that already contains transactions must show an explicit merge preview before uploading or replacing data. Amount and date matches alone must not silently collapse separate transactions.

Show a visible "Needs reconciliation" notice near the balance and a marked transaction row exposing both versions. Explain that totals retain the last agreed version; the owner may continue using the app and resolve conflicts later.

Use reliable transaction references to recognize duplicate captures where available. Reference identifiers must be interpreted within their issuer and financial-account scope; do not assume every order identifier identifies exactly one financial movement. Automatically deduplicate only when a reliable reference and the financial details agree. A matching reference with different amounts or accounts requires explicit conflict resolution. Otherwise flag likely duplicates for explicit review, keeping raw capture content local. Exact reference eligibility and normalization remain unresolved.

Concurrent changes to an account's balance checkpoint require explicit resolution. Keep the balance amount paired with its effective date; never choose these fields independently.

Concurrent changes to the same financial record require explicit resolution even when they change different fields. Apply this consistently to transactions, accounts, budgets, bills, debts, and other synced financial records; do not automatically combine fields.

When conflicting versions of a new transaction have no previously agreed version, exclude the unresolved transaction from headline totals, preserve both versions, and clearly mark the balance as needing reconciliation.

The initial merge preview supports mapping matching financial accounts and categories, keeping distinct records, and resolving suspected duplicates before committing. Preserve the existing local ledger until the merge succeeds; never silently replace it.

Cross-record validation during reconciliation and exact reference eligibility remain implementation-design work.
