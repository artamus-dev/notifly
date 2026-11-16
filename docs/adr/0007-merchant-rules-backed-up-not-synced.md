# Merchant rules are backed up but not synced

Merchant rules live in a local Room table, so the encrypted local backup carries them with the rest of the database, but they are not among the synced records listed in ADR 0004. Rules are hand-edited, so losing them on restore would cost the owner real work, unlike category choice counts, which rebuild themselves and stay out of backup. We kept them off sync because a rule names merchants (financial content) and because rules on two devices can disagree in ways the explicit conflict resolution of ADR 0003 does not yet cover; account-to-app links, which rules for accounts depend on, are already device-local.

## Consequences

- A second approved device starts with no merchant rules and learns its own until rule sync is designed.
- Rules that point at a deleted or archived category or account are inert rather than removed, so a restore never silently changes what the owner set.
- A rule's account part is also inert when the account is no longer linked to the rule's app, which is the usual state after restoring onto a device with different links; its category part keeps working.
