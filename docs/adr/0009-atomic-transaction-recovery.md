# Restore a deletion atomically or leave it deleted

Recovering deleted transactions restores the complete selected deletion and its
valid bill, debt and mission relationships in one database transaction. If an ID
has been reused or a required relationship has changed, recovery fails without
writing anything. We rejected restoring only the still-valid subset: it can leave
balances and payment progress telling different stories and make an Undo appear
successful when part of the person's financial record is still missing.

Bulk recovery initially uses the existing temporary Undo snackbar. Persistent
trash and explanatory local edit history are separate future work described in
[Transaction recovery](../RECOVERY.md). Local Undo never overrides the existing
policy requiring explicit resolution of sync conflicts.
