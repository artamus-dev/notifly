# Preserve reconciliation evidence locally

For issue #193, save reconciliation records with their original financial evidence and manual, account-specific statement matches. Unlike a balance checkpoint, a reconciliation record never changes the estimated balance or creates an adjustment. Retain the selected day's local time-zone boundary; comparisons start after the latest still-valid reconciled comparison, or the financial account's balance checkpoint for the first comparison.

Financial changes affecting the comparison mark it Changed and require a fresh comparison, even when changes cancel out in the total. Preserve the original evidence rather than silently recalculating or revalidating it. This needs minimal financial snapshots independent of issue #192's broader trash and edit history; raw notification bodies and OCR images are never part of that evidence.

Include reconciliation records in encrypted backups but keep them device-local until a sync design explicitly covers their evidence and relationships. This is a deliberate scope exception to the supporting-financial-record direction in ADR 0004; financial accounts and their balance checkpoints retain that ADR's sync policy. A restored reconciliation record must be checked against the restored ledger before it can serve as a valid comparison boundary.
