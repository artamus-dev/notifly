# Tags are backed up but not synced

Tags and their links to transactions live in local Room tables, so the encrypted database backup carries them, but they are not among the synced records of ADR 0004. The self-hosted sync protocol uploads only a confirmed transaction's title, amount, type, category, date, fee and account names; notes and mission links already stay on the device. Syncing tags would need a protocol change in the server repository and rules for two devices that rename or delete the same tag differently, which the explicit conflict resolution of ADR 0003 does not cover.

Tags are kept beside the transaction rather than on it. Tagging never bumps a transaction's revision, changes its review status or queues a sync change, so it cannot alter money, budgets or what the server holds.

## Consequences

- A second approved device starts with no tags until tag sync is designed.
- The transaction CSV export carries tag names, so moving a ledger by file into an empty ledger keeps them; a row skipped as a duplicate gains no tags; import reuses a tag whose name matches ignoring case and creates the rest.
- Deleting a tag removes only its links. Undoing a transaction deletion restores its tags, except any tag deleted in between. Resolving duplicates moves the discarded copies' tags to the kept transaction.
