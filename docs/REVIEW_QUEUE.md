# Review queue

The Needs review filter of the transaction list is the queue, split into two groups
with their counts. Date order is kept inside each, and an empty group has no heading.

- **Needs an answer:** captured drafts, rows whose account is unavailable and rows in
  unresolved duplicate groups.
- **Ready to confirm:** everything else.

Income and expense rows in peso without a fee show an account and a category chip. A
choice saves at once, keeps the row in Needs review and offers Undo in the top bar, which
restores the earlier values, or brings the draft back. A draft with no open account asks
which account paid (or received it) instead, offering up to two accounts from the draft
editor's own sources: past use of the same description from that app, else accounts linked
to the app. None is preselected. Answering turns the draft into a review row; it never
confirms. A choice is refused when the row changed, its account or category is no longer
available, or it would match another capture.

Transfers, fees, foreign currency and duplicate groups have no chips. Tapping any row opens
the full editor, which can change the amount and confirm in one go. Confirming is its own tap
on the row's ring. **Confirm all** closes the Ready group when it holds two or more rows,
previews their totals first and confirms exactly those rows. The add button is hidden while
the filter is on because it would cover the rings.

A saved confirm closes the ring into the tick and vibrates once; Confirm all vibrates once
for the whole group. The confirmed row stays for a moment to show its tick while the save
and Undo happen at once. A refused confirm shows no tick and does not vibrate.

When no stored row or captured draft waits and no other filter or search is on, the queue
says "Every ping, checked." It is never shown while loading or after a read error, nor while
"Hide interest & cashback" hides rows that still wait.

Home shows the queue one row at a time: ready rows first in queue order, then rows that
need an answer, with the same chips and the same rules. A draft with no open account keeps
Confirm disabled until one is chosen, a draft that has one opens its editor, and a possible
duplicate opens the duplicate review instead of offering Confirm. Later only moves past a
row for this session, and Undo of a confirm brings that row back.

With two or more drafts, the Needs an answer group links to the existing Assign accounts
flow for bulk assignment; its separate Assign and confirm action explicitly confirms the
selected drafts.

Assign accounts and Review bills group rows by the day the alert arrived, newest first.
A draft whose transaction date is another day also shows that date, for example a shared receipt
from last week. Once the log entry is removed, the transaction date is used instead.
Each row shows the amount, time, source app and, while its log entry still has kept raw
text, a two-line excerpt of the notification, so an item can be recognized without opening
it. Hiding amounts also hides the excerpt, because notification text can state the amount.
A row whose kept text is about to be removed says in how many days; see
[NOTIFICATIONS.md](NOTIFICATIONS.md) for when that starts.

Discarding one draft or dismissing one bill takes effect at once, and Undo in the top bar
brings it back until you leave the screen. Bulk deletes ask first and can also be undone.

The Bills review screen lists statement drafts above detected bills. They open one at a time
and have no bulk confirm, because a draft can be missing figures only the person can fill in.

Batch confirmation previews eligible counts, separate totals for each currency
and transaction type, and excluded duplicate counts. Failure retains selection.
Totals use exact minor units; an overflowing total is explicitly unavailable.

Captured drafts have PHP amounts; current persistence also accepts PHP only.
Currency-specific summaries preserve existing transaction currencies without
adding support for writing another currency. OCR confidence warnings and rule
conflicts are deferred: confidence is not persisted, and rules belong to #189.

Validation uses isolated synthetic data. Raw notification bodies and OCR images
are not added to saved screen state, logs, or network payloads.
