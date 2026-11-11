# Reference duplicate review

GitHub issue: https://github.com/artamus-dev/notifly/issues/165

`TransactionStatus.DUPLICATE` is persisted in the existing string status column
(Room schema 31 is unchanged). An incoming transaction matches when a nonblank
`IdentifierType.REFERENCE` value and its exact `Long` amount and currency match
an existing transaction of any status. Only outer whitespace is trimmed. Case,
punctuation, leading zeros and internal whitespace are significant. Transaction
and Order identifiers alone never match. Equal amounts alone never match.

Detection changes only the incoming row. A confirmed match keeps counting and
keeps its links. Duplicate candidates count toward review badges and appear in
the Needs review filter with a Duplicate label, but never enter balances,
confirmed statistics, mission progress or confirmed-only sync. Their source app,
capture link and typed identifiers stay on-device. Original capture bodies retain
the existing optional retention policy. An unassigned captured draft remains a
draft outside the ledger; assigning its account runs the same detection before
it can count. Sharing an image and notification capture use the same DAO path.

Open any unconfirmed member of an unresolved group to inspect candidates and
choose one to keep. A confirmed member opens its usual details and editor, with
a **Review duplicates** action for the group; Back from that review returns to the
details. A failed resolution shows its error beside the keep action. The confirmation explains that the other rows will be deleted, including
their usual bill/debt link cleanup. This operation has no Undo. The existing
**Duplicate transaction** action remains a separate manual copy action and clears
identifiers/capture provenance as before.

## Public contract for other review actions

- `duplicateReferences()` extracts conservative Reference keys.
- `hasDuplicateReference()` compares exact amount/currency plus a shared key.
- `duplicateGroup(transaction, rows)` returns the connected component of shared
  references, so multiple IDs and more than two candidates form one group. Include
  **all statuses**, including confirmed rows, in `rows`.
- `requiresDuplicateResolution()` is true if a group contains a Duplicate row.
  Ordinary/bulk confirmation must skip the **entire** group, including an original
  Needs review row. `TransactionsState.duplicateIds` exposes those member IDs for
  the current ledger, before search or status filtering. A confirmed member can
  still be edited; no detection silently changes it.
- `TransactionRepository.resolveDuplicates(keepId, candidateIds)` receives the
  complete IDs the person inspected. It reloads/validates the group under the same
  Room writer transaction as deletion, link cleanup, retained-row confirmation and
  sync queue writes. A late capture or competing choice rejects a stale group
  without writing. Retrying the same successful choice is a no-op. The survivor
  retains the group's distinct identifiers for future detection; it keeps its own
  source/account/capture provenance. Normal account/category and deletion/FK
  validation still applies; a failure rolls the whole operation back.
- `TransactionDao.saveLocally` rejects direct confirmation of unresolved existing
  candidates. New rows with references are detected here, including imported rows
  and assigned drafts. Transfer duplicates stay unconfirmed until resolution;
  ordinary own-account transfers retain their existing confirmation behavior.
  Automatic transfer pairing skips existing rows in an unresolved group, so a
  later unrelated leg is saved on its own instead of failing its capture.

Home bulk review and future split actions must use this contract rather than
promoting `DUPLICATE`, or selecting a group winner as a side effect of bulk confirm.
Bill payment linking excludes unresolved groups and rejects duplicate rows.

## Import, export and backup

Capture receipt reservation is unchanged: replaying the same posting is skipped
before reference detection. Exact import replay remains idempotent. Imports with
explicit references keep distinct identifiers when testing exact replay; a new
record with matching reference but different provenance becomes a candidate.
Reference-free CSV/import replay retains the legacy comparison that ignores local
identifiers. CSV exports include the Duplicate status but continue to exclude all
notification identifiers and raw bodies. Reading that CSV resets rows to review
(own-account transfers keep their existing exception); a CSV is not a group backup.
Encrypted local backups preserve statuses and identifiers together without a new
table or migration. Older app versions cannot interpret `DUPLICATE`; use a build
that understands this state when restoring a backup containing it.
