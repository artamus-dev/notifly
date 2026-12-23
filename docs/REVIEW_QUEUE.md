# Review queue

Issue #190 extends the existing transaction list in Notifly's Material 3 design.
The confirmed scope is All in review, Account issues, and Possible duplicates,
in date order with an independent remembered position for each filter.

Account issues include captured drafts that need account assignment and review
transactions whose account is unavailable. Account suggestions are not proof of
an account match. The queue does not infer confidence from a chosen account.

Ordinary income and expense drafts can have their account, category, and amount
corrected inline. Save retains Needs review; confirmation is a separate action.
Transfers, complex edits, and duplicate resolution use the existing full editor.
Unresolved duplicate groups cannot be corrected or confirmed through this shortcut.
The existing Assign accounts flow remains available for bulk draft assignment;
its separate Assign and confirm action explicitly confirms the selected drafts.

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

Unsaved corrections survive recreation and save or validation failures.
Leaving them through navigation or switching rows asks before discarding them.
Batch confirmation previews eligible counts, separate totals for each currency
and transaction type, and excluded duplicate counts. Failure retains selection.
Totals use exact minor units; an overflowing total is explicitly unavailable.

Captured drafts have PHP amounts; current persistence also accepts PHP only.
Currency-specific summaries preserve existing transaction currencies without
adding support for writing another currency. OCR confidence warnings and rule
conflicts are deferred: confidence is not persisted, and rules belong to #189.

Validation uses isolated synthetic data. Raw notification bodies and OCR images
are not added to saved correction state, logs, or network payloads.
