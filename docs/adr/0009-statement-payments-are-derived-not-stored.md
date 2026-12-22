# Statement payments are derived from dates, not stored links

A card statement's paid amount is computed whenever it is shown: the confirmed transfers into the card dated after its closing date and no later than the next closing date: the card's next statement day, or the next stored statement's closing date when that comes first. No payment-to-statement link is stored. Editing, deleting or confirming a transfer therefore recalculates every statement without cleanup, and spending can't count twice because transfers are never spending.

We rejected storing allocations (chosen by the person or assigned by the app). They need a join table that goes stale whenever a transfer changes, a picker for which statement a payment belongs to, and a rule for re-assigning when a statement is edited, all to reproduce what the dates already say.

## Consequences

- Only the latest statement can have an amount still due. A newer statement's closing balance already includes the older one's unpaid part, so the older one is history ("carried to next statement"), not a second debt.
- A payment larger than the amount still due lowers the card's current debt only. It is never credited to the next statement, whose closing balance already reflects it.
- Refunds and other income on the card are not statement payments; banks show them on the next statement.
- Card statements are entered by the person, not computed, because the ledger never sees interest, fees or missed charges. A bank's notification can propose the figures it states as a statement draft (issue #236); drafts are stored apart from statements and count only once the person confirms them. They are backed up with the database and, like merchant rules (ADR 0007), not synced.
