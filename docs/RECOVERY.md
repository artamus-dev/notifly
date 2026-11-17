# Transaction recovery

Agreed delivery scope for [issue #192](https://github.com/artamus-dev/notifly/issues/192):
implement bulk-delete Undo first, and document the design of persistent transaction
trash and local transaction edit history. The latter two features are not delivered
by the bulk Undo change.

## Bulk-delete Undo contract

Transactions selection and account review reuse the existing deletion confirmation
and Material Undo snackbar. The snackbar uses its existing accessible action and
long duration; recovery is temporary and does not survive process death. No new
trash screen or persistent recovery store is introduced in this phase.

Deletion and recovery each form one database transaction. Capture the actual
records being deleted inside the write transaction, deduplicate IDs, and retain
the exact saved amounts, fees, accounts, types, statuses, and relationships needed
for recovery. Empty selections do nothing. A failure leaves the ledger unchanged.

Undo restores the whole deletion together, including valid bill settlements, debt
payment and disbursement links, and explicit mission links. Restoring an expense
or transfer must not double-count a payment or mission contribution. Transactions
still in review stay in review and do not affect the headline balance. Restoring
a transaction is not a new confirmation or a new capture.

If an ID has been reused, a linked parent has changed, a reference now conflicts,
or any other validation fails, reject the entire recovery and explain the failure.
Never overwrite a newer record, silently strip a relationship, silently change
review status, or restore a valid subset. A repeated recovery must not create a
second transaction or a second payment. Keep money in exact `Long` minor units.

Tests use isolated synthetic records and exercise the production database
transaction boundary for rollback and relationship integrity. Include mixed review
statuses, transfer fees, repeated IDs, stale selections, reused IDs, changed or
missing parents, duplicate references, and failure partway through restoration.

## Future transaction trash

The agreed retention policy is **30 days, with at most 1,000 transactions** and
an explicit permanent-delete action. Deleted transactions remain outside balances,
budgets, Stats, and mission/debt/bill progress until successfully restored. Trash
is a recovery aid, not a backup.

The future surface should identify what was deleted and when, state its remaining
recovery period, and offer Restore and Delete permanently. Permanent deletion
requires explicit confirmation. Restore follows the same all-or-nothing conflict
and linked-record validation contract as bulk Undo. It cannot recreate a removed
account, bill, debt, or mission by guessing at its former financial meaning.

Before implementation, resolve these open decisions explicitly:

- Whether capacity expiry evicts the oldest transactions or whole deletion groups,
  including what happens when one deletion exceeds 1,000 transactions.
- Whether restoring a deletion group is mandatory or individually selected
  transactions may be restored as one new atomic selection.
- The time source and cleanup schedule for expiry, including clock changes.
- The minimum recovery payload, encryption and raw-provenance exclusions, plus
  whether trash belongs in portable backups and how restore affects its age.
- How deleted-record identity and sync deletion receipts prevent resurrection by
  another device. Local recovery cannot bypass explicit sync conflict resolution.

## Future transaction edit history

History is **local and explanatory only** in the first design. It explains important
confirmed-transaction changes: amount, financial account (including both sides of
a transfer), type, review status, and bill/debt/mission relationships. Show the
previous and resulting financial facts with the change time. No revert action is
included; future reversion would need its own conflict and relationship rules.

Do not retain raw notification text, capture extras, or OCR images in history.
History must not affect balances, create transactions, or imply that a transaction
was confirmed by someone who only corrected a draft. Apply the existing app lock,
hidden-amount behavior, Material roles and accessible labels to its eventual UI.

Before implementation, decide retention and storage limits, which operations
produce entries (including imports, bulk edits, restores and sync), whether an
entry represents one transaction or one user action, backup inclusion, and what
permanent transaction deletion erases. A local explanation is not evidence of
another device's actions or an immutable audit trail.

## Related decisions

- [Atomic recovery](adr/0009-atomic-transaction-recovery.md)
- [Explicit sync conflict resolution](adr/0003-explicit-sync-conflict-resolution.md)
- [Synced financial records](adr/0004-synced-financial-records.md)
