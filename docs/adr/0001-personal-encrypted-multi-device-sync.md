# Personal encrypted multi-device sync

Notifly will support a single person's phones and tablets with end-to-end encrypted sync: only approved devices can decrypt financial content, and the sync service operator cannot. Each device can view, add, edit, confirm, and delete transactions while offline; this requires explicit conflict and recovery policies instead of relying on a single writable device.

The initial scope is confirmed transactions and the financial records needed to interpret them. Notification permissions, raw notifications, OCR images, and unconfirmed captures remain local. Sharing access with other people is outside the first version. Sync is off by default and explicitly enabled; the app remains fully usable without sync and during service outages.

Version one will use a hosted sync service without requiring the owner to operate a server. Use Google sign-in initially for the Android-first release, independently of device approval and financial-content decryption. Roll out to the owner's devices first, then an opt-in tester group. The personal prototype has a zero-peso hosting budget and must not require a billing account; reassess before inviting testers. No paid hosting or billing enrollment is authorized. Provider feasibility remains under investigation.

Disconnecting a device preserves its local finances and leaves other devices syncing. Deleting all cloud data is a separate, clearly explained action requiring separate confirmation. A disconnected device must not silently re-upload its old data. A returning device reconciles against current cloud state and preserves unsent edits for review; edits to remotely deleted records cannot silently restore them. After cloud deletion, uploading again requires explicit setup. Cloud-deletion retention semantics remain unresolved.

Attempt sync automatically when the app opens and after changes, with background attempts and manual retry. Show pending changes, last successful sync, and actionable failures. Background delivery may be delayed. A queued change is not delivered until the remote service acknowledges it.

The service may see sign-in identity, approved-device metadata, sync times, and encrypted payload sizes. Minimize and disclose that metadata. Amounts, names, notes, financial references, and other financial content remain encrypted; reference matching happens on devices without sending plaintext references to the service.

These scope decisions were agreed during the design interview. The feature is not implemented. Enrollment and recovery are recorded in [ADR 0002](0002-device-enrollment-and-recovery.md); conflicts and joining existing ledgers are recorded in [ADR 0003](0003-explicit-sync-conflict-resolution.md); financial record scope is recorded in [ADR 0004](0004-synced-financial-records.md). Encryption protocol, reconciliation details, and backend design remain unresolved. This decision changes the current local-only product disclosure and will require updated disclosures before release.

The self-hosted server is a separate, owner-readable track and does not satisfy this ADR; see [ADR 0017](0017-bidirectional-self-hosted-sync-contract.md).
