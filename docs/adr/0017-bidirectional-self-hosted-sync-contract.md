---
status: accepted
---

# Bidirectional self-hosted sync contract

Notifly will make the self-hosted server two-way for confirmed transactions on the owner-readable track, not the end-to-end encrypted hosted track. Follow-ups 1-5 below are implemented (#224, KI-042), except the purge and stale-device controls, which are deferred. Two-way sync needs a managed server: one with an administrator credential, where the server owner approves each device. On any other server the app stays upload-only and says why.

## Two tracks, not one

- **Self-hosted track (this ADR).** A server run by its owner. It stores allow-listed confirmed transaction fields in a form the server owner can read; TLS pinning protects transit only. Notifly must never describe it as end-to-end encrypted, and the server owner can see, edit and delete every stored row.
- **Hosted track (ADRs 0001-0005).** End-to-end encrypted, operator-blind, unbuilt, with no cryptography chosen. This server is not that service and does not satisfy those ADRs. Later work on one must not weaken the claims of the other.

The server owner sees: the allow-listed fields of every synced transaction (title, amount, currency, type, category, date, fee), the names of its accounts, device names, network addresses, request times and sizes. Notes, raw notification text, OCR images, capture ids, account ids, last four digits and account balances never leave the phone. The server encrypts stored rows at rest, but its owner holds the key.

The server owner is trusted for availability and for the data they store, not for the person's judgment. Device approval is the server owner's act in the server dashboard. It is not the QR/recovery-code flow of ADR 0002, which belongs to the hosted track. Everything the server returns is untrusted input.

## Scope of the first two-way version

Confirmed transactions only, the same fields as `SyncTransaction`. Accounts, categories as records, budgets, notes, bills, debts, goals, tags and account-to-app links (ADR 0004's wider scope) stay local until a later ADR. Consequence: a downloaded transaction carries no financial account, and the receiving device cannot place it on its own.

Account names are the one addition to those fields, so the server can show which accounts money moved between. They are labels for the server owner, not synced content:

- They are sent only to a server that reports `syncAccountNames`; an older one refuses the whole batch.
- The first sync with such a server sends every confirmed transaction once more, after any merge preview is approved. Renaming an account sends its transactions again at the next sync, and a restored backup sends all of them. Both are queued after the download, so another phone's edit is not mistaken for a conflict.
- Sending a name gives the row a new revision. Another phone that edited or deleted the same row and has not synced yet is asked to choose a version, as after any other upload.
- This app does not read them back and does not compare them, so a different name is never a conflict and never picks an account here. With several phones, the server shows the names from the phone that uploaded the row last.
- A row with an undecided server version is not sent again for its names. Accepting an incoming transaction still uploads nothing, so the server learns its account only when the row is next sent.

## Downloaded rows are incoming transactions

A downloaded row never lands as confirmed. It keeps its sync id and the revision it arrived with, so accepting it updates the server row instead of creating a duplicate. It becomes an **incoming transaction**, held outside the transaction table and listed under Synced changes. The person assigns an account on this device, which confirms it; only then does it move balances. A transfer needs both accounts and is accepted one at a time. This keeps the existing rule that pending rows never change the headline balance, and never invents an account. Entries written by the server owner through the v2 shared ledger or webhooks use the same path.

Discarding an incoming transaction is local only. It records that this device declined the row, never uploads a delete, and never creates a tombstone for the other devices. Only deleting a confirmed transaction propagates.

A new or replacement device can accept many incoming transactions at once, after a preview of the count, the date range and the total per currency. Accepting is the explicit confirmation. The server is not a full backup: accounts, budgets and the other local records come back only from a verified backup file.

Amounts stay `Long` minor units end to end. A downloaded row that fails the local validation (amount below 1, a value above 2^53 - 1, unknown type or currency, text outside its length limit) is quarantined with its reason and never rounded, defaulted or repaired.

## Identity and versions

- Each transaction gets a permanent random sync id when it first becomes eligible to sync. Local database ids stay local. Server rows are keyed by sync id, not by device and local id.
- The server keeps one ledger-wide, strictly increasing revision per accepted change, a per-row revision, and tombstones. A device keeps a download cursor and, for each row, the last revision it has seen.
- An upload carries the row's sync id, the revision it was based on (empty for a new row), and a change id. The server applies it only when the base revision is still the row's current revision. Otherwise it returns a conflict with the current version and applies nothing. There is no last-write-wins.
- Replaying a change id returns the original outcome and changes nothing. A batch is atomic, and a queued change is delivered only when the server answers 200 (as in ADR 0001 and the current protocol).
- The download cursor moves only after the downloaded rows are committed locally in one transaction. Process death before that commit repeats the download and applies nothing twice. Cursors and revisions are integers no greater than 2^53 - 1. A feed that moves the cursor backward, or returns a row at a lower revision than this device already holds, is treated as a replaced or restored server: sync stops, nothing is applied, and the person is told to re-trust or re-pair.

## Conflicts and deletes

- A conflict keeps both versions on the device: the local edit and the server's current version. The row shows "Needs reconciliation"; this phone's version stays in totals until the person decides, and an incoming row stays out of them. Counting this phone's version replaces ADR 0003's "last agreed version" on this track: the person has already seen and confirmed it here, and swapping an older amount back into the balance would look like lost work. The person picks a version, and the choice uploads based on the current revision.
- A delete is a tombstone with a revision. An edit based on an older revision than a tombstone, or a delete based on an older revision than an edit, is a conflict, never a silent resurrection or loss. A person's later re-confirmation of a deleted row is an explicit new change.
- A received edit or tombstone never changes a confirmed row on its own, even when this phone has no edit of its own. It waits under Synced changes until the person approves it. An approved deletion runs through the normal delete path, so link cleanup keeps working. If that path refuses, because of a linked bill, debt, share or split, the version keeps waiting and the reason is shown. Identical versions settle without a question.
- Deleting one line of a split purchase deletes every line, so a received deletion is refused while the server still holds other lines. The lines also share a title and date, so a received change to either is refused unless every line received the same one.
- The server keeps every tombstone; purge and stale-device controls are not built yet. When they are, a purge must not pass the cursor of any approved device that has not caught up, unless the server owner has marked that device stale in the dashboard. A stale device, or any device that has been disconnected, must run a full compare with a merge preview and never uploads from its old state blindly.
- Two devices that independently record the same real purchase hold two sync ids. They are duplicates for review (`DUPLICATE_REVIEW.md`), merged only on a reliable reference plus matching details, otherwise flagged and never auto-collapsed.

## Existing data, restore and recovery

- Rows already uploaded under the current device-scoped protocol are adopted through a mapping from device and local id to sync id, so a re-upload does not duplicate them.
- A verified restore (ADR 0013) keeps pairing, but its stored base revisions are as old as the backup. The restored device resyncs from cursor 0 in compare mode. Anything the server holds in a newer revision conflicts instead of being overwritten. This replaces ADR 0013's statement that a restored version can update a matching server row, once sync ids exist.
- Revoking a device blocks future access and cannot erase what it already downloaded. Replacing a certificate or the whole server needs a fresh pairing and compare.

## Consequences

Required follow-up work, each its own issue and PR:

1. Sync id and revision bookkeeping in the app database, with a migration that preserves existing rows.
2. The versioned change feed, device roles that let every approved device read and write (today a protected primary device exists), tombstones, conflict responses and purge rules in the server repo's protocol document and code, including the mapping for existing device rows.
3. Download, validation and quarantine, and the incoming-transaction review and bulk accept preview.
4. Conflict state, "Needs reconciliation" and the reconciliation screen.
5. Stale device, restore and recovery flows.
6. Wider record scope (ADR 0004), after 1-5.

Review, reconciliation and preview screens follow `DESIGN.md` and keep accessibility (labels, focus order, large text) as in other review flows.

Release gate: the privacy text and the sync settings copy must change before any release that downloads, and must keep stating that the server owner can read the data.

Test matrix required of the implementation, using isolated synthetic data: offline divergence on two devices; replayed and duplicated deliveries; concurrent edits to the same row, and to different fields of it; edit against delete and delete against edit; tombstone then re-confirmation; a stale device after a purge; restore of an older backup against a newer server; a new device accepting a bulk preview; amounts at 2^53 - 1 and 2^53; invalid and hostile server rows; process death between download and commit; revoked device; changed certificate. A passing automated run does not replace manual two-device verification.

Sharing with other people is a separate decision: see [ADR 0018](0018-household-ledgers-share-contributed-transactions.md). Its app part builds on follow-ups 1-4 above; its server part does not.
