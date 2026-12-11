# Preserve self-hosted pairing on verified restore

The Android app keeps its existing server pairing across a restore when the backup proves it belongs to that pairing. A managed server protects its primary device, so replacing the pairing can prevent uploads. Trusting every backup would let an unrelated ledger reuse server transaction IDs.

A backup made while uploads are enabled includes a device-bound authentication proof covering the database snapshot and the pairing identity. It contains no usable server credential. Before replacement, sync stops and the restored database preserves both the live transaction and upload sequence high-water marks. It regenerates pending uploads for confirmed PHP transactions with fresh change IDs. The restored version can update a matching server transaction. Restore does not issue deletes for transactions absent from the backup, so newer server-only rows remain.

For a legacy backup or a backup from another pairing, keep the existing credential and pause uploads before replacing the database. The backup remains usable for local restore. A later backup verified for that pairing can resume uploads. Moving the primary identity to a replacement phone requires a separate server recovery flow.
