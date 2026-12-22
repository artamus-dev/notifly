---
status: accepted
---

# Household ledgers share contributed transactions

A household ledger is a separate, shared place where people each contribute confirmed transactions they choose to share. It is not a second view of anyone's personal ledger. This ADR settles membership, invitations, permissions, ownership and the personal/shared boundary only. No part of it is in the app, which needs the two-way contract in [ADR 0017](0017-bidirectional-self-hosted-sync-contract.md) first (its follow-ups 1-4). The server part does not: household rows carry their own ids and revisions, so it is built first and separately (see [Server decisions](#server-decisions)). The app's privacy text keeps describing the current build.

## Track and trust

- **Self-hosted track only.** A household ledger lives on a self-hosted server. The server owner can read every shared row, as in ADR 0017, and may not be a member. Notifly must say so on the invitation, in the household settings and in the privacy text. The end-to-end encrypted hosted track (ADRs 0001-0005) needs per-member key distribution, which nothing has designed. It gets no household ledger until a later ADR.
- The server's existing "shared ledger" (the store that holds one owner's synced rows) is not this feature. Use "household ledger" for this one.
- **The server enforces permissions.** Every request is checked against the caller's membership and role, deny by default. The app hides controls a role cannot use, but hiding is never the control. A request for a household the caller is not in, or for an id that does not exist, gets the same answer, so ids cannot be probed. Everything the server returns is untrusted input, as in ADR 0017.

## Personal and shared are separate

- A person's personal ledger, balances, reports and review queue never contain household rows. Household rows are not incoming transactions (ADR 0017): they are read-only to everyone but their author, take no account on the reader's device and never move a reader's headline balance.
- A household ledger shows its own totals per currency, grouped by who shared the rows. Amounts in different currencies are never added (ADR 0016). Notifly does not compute who owes whom or settle between members; that needs its own ADR.
- Nothing is shared by default, and there is no rule that shares automatically. Only a confirmed transaction can be shared, never a pending, unrecognized or quarantined one. The person shares it explicitly, one row or a bulk selection with a preview of the count, date range and total per currency. Sharing is the explicit confirmation.
- A shared transaction carries only the fields ADR 0017 allows: title, amount, currency, type, category, date and fee. Notes, account ids, capture ids, raw notification text and OCR images never leave the phone. Amounts stay `Long` minor units end to end, with the same validation and quarantine as ADR 0017 for any row that fails it.
- A shared transaction stays owned by the person who shared it. Its edits and deletion by that person (from any of their approved devices) update the household copy under ADR 0017's revision rules. Editing a shared row says it is shared. Deleting a personal transaction that is shared asks first, and states that the shared copy is removed for everyone. Removing only the shared copy keeps the personal row. A bulk delete or import cleanup that includes shared rows asks the same question once, with the count.
- Share state comes from the server, never from a restored backup. Restoring an older backup (ADR 0013) or replacing a device never re-shares a row, and never restores one that was unshared or removed; it resyncs in compare mode as in ADR 0017.

## Members, roles and permissions

A **household member** is a person, not a device. Their own approved devices (ADR 0017) act for them and share one membership. A new device joins an existing membership only when a device already in it confirms; the server owner approving a device never grants household access. Roles:

| Role | Sees all shared rows | Shares and edits own rows | Removes others' rows | Invites, removes members, changes roles | Dissolves the household |
| --- | --- | --- | --- | --- | --- |
| Owner (exactly one) | yes | yes | yes | yes | yes |
| Member | yes | yes | no | no | no |
| Viewer | yes | no | no | no | no |

- Every member sees every shared row and who shared it. There is no per-row or per-member hiding in the first version. The invitation says this before the person accepts, and people who want a row private do not share it.
- Demoting a member to viewer keeps the rows they shared as read-only history, with the same removal choice as leaving. Rows kept from a former member or a viewer stay in household totals and are marked as such.
- Nobody, owner included, edits another person's shared row. The owner can remove it; the row then shows who removed it and when.
- Changing a role, removing a member and dissolving the household are explicit confirmations that name the consequence. Role changes apply on the server at once; a device offline keeps its old controls but the server rejects anything its role no longer allows, and the app says why.

## Invitations

- Only the owner invites. An invitation names the role, is single-use, expires, and can be revoked before use. The invitee sees the household name, the owner, the role and what members can see, then accepts or declines. A decline reveals nothing about the household beyond what the invitation showed.
- The invitation travels out of band and is bound to a short verification code shown on both phones, so a copied or forwarded invitation does not silently admit someone else. The server owner's dashboard approval of the invitee's device (ADR 0017) remains separate; membership never grants device access or the reverse.
- The number of members and open invitations is bounded; the limits belong to the server protocol.

## Revocation, leaving and ownership

- Removing a member, or a member leaving, blocks every future read and write at once. It cannot erase what their devices already downloaded, and the app must not claim otherwise (as ADR 0002).
- The owner removing a member chooses what happens to that member's shared rows: keep them as read-only history (default) or remove them. A member leaving chooses the same for their own rows. Neither touches the person's personal ledger.
- The owner cannot leave. They transfer ownership to another member, who must accept, or dissolve the household. Dissolving removes the household's rows for everyone, tells members first, and leaves every personal ledger untouched.
- Re-inviting a removed person starts a new membership. Their old shared rows do not return to their ownership unless the owner kept them and the person re-shares explicitly.

## Conflicts

Only an author edits a shared row, so conflicts on one row come from that author's own devices and follow ADR 0017 (revisions, "Needs reconciliation", no last-write-wins). The new cases:

- **Owner removal against author edit.** Removal is a tombstone with a revision. An edit based on an older revision conflicts instead of resurrecting the row. The author sees "Removed by the household owner" and may share it again as a new explicit share, never automatically.
- **Role or membership change against queued writes.** Writes queued by a device after the person lost the permission are rejected, kept locally and shown as not shared, never retried blindly and never dropped.
- **Ownership transfer in flight.** Exactly one owner exists at any time; the server rejects a second claim.
- **Same purchase shared by two members.** Both rows stay. Duplicate review (`DUPLICATE_REVIEW.md`) may flag them for the reader but never merges across authors.

## Server decisions

Settled on 2026-12-22 with the project owner while building the server part. The wire contract is section 7 of `docs/PROTOCOL.md` in the server repo.

- **Household-only access.** Approving a device used to let it read the server owner's whole ledger, so a member's phone would have gained that too. The server owner now chooses between full approval and household-only approval, which opens household routes and nothing else. Household routes need device approvals to be on.
- **The inviter confirms the code.** Accepting an invitation shows a 6-digit code on both phones and admits nobody. The owner compares and confirms. A second phone is linked to a person the same way, confirmed by a phone that person already uses.
- **Limits.** 10 members and 5 open invitations per household, 5 households and 10 phones per person. Invitations and phone links last 24 hours.
- **Lost owner.** If an owner loses every linked phone, the server owner can make an existing full member the owner with a command on the server itself. Members see that the server owner made the change. It gives the server owner no membership. A household with no other full member cannot be recovered this way.
- **Dissolving takes 24 hours.** "Tells members first" means the household shows when it ends. Until then members can read and remove rows, nobody can join or share, and the owner can cancel. The implementing agent chose the 24 hours (to match invitations) and the 10-phone limit.
- **Pairing again makes a new person.** The server cannot tie a reinstalled app or a replaced only phone to the old one. The person needs a new invitation and shares again as new rows, and the owner removes the old membership and its rows. The app should suggest linking a second phone.
- **Currency.** PHP only, as for the rest of the self-hosted server (KI-041). The app adds totals itself, because a sum can exceed what JSON numbers carry exactly.

## Consequences

Required follow-up work, each its own issue and PR. Items 2-4 come after ADR 0017's follow-ups 1-4:

1. Server protocol and code: member identity, households, invitations, roles, per-request authorization, household change feed and tombstones, in the server repo's protocol document.
2. App data model: household, membership and share bookkeeping, with a migration that preserves existing rows.
3. Household screens: create, invite, accept, members and roles, shared feed and totals, share and unshare with preview, leave, remove, transfer, dissolve. They follow `DESIGN.md` and keep accessibility (labels, focus order, large text, no color-only roles).
4. Privacy text, sync settings copy and the invitation copy, plus localization (`docs/LOCALIZATION.md`).

Release gate: no release may download or upload household rows until the privacy text states that the server owner and every member can read what is shared, and that removal cannot recall it.

Test matrix required of the implementation, using isolated synthetic data: a non-member, an expired, revoked or reused invitation, and a guessed household id all denied with identical answers; a viewer write and a member removing another's row rejected; a personal row never present in any household request or response; a personal balance, report and review queue unchanged by household rows; amounts at 2^53 - 1 and 2^53 and invalid or hostile server rows; removal and role change while a device is offline; owner removal against author edit; leaving with rows kept and with rows removed; two simultaneous ownership transfers; re-invitation after removal; a shared row deleted from the personal ledger; revoked and replaced-certificate devices; process death between download and commit; a household-only phone refused on every personal ledger and sync route; an accepted invitation or phone link that admits nobody before the inviter confirms, and a wrong code; the member, invitation, household and phone limits; owner recovery by the server owner, and its refusal for a viewer or a member without an approved phone; a phone paired again; dissolving just before and at 24 hours, cancelled in time, and shares refused meanwhile. A passing automated run does not replace manual two-person, two-device verification.
