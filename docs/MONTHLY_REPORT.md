# Monthly report

Use Settings → Your data → Export monthly report to save a designed PDF for one calendar month.
It is a readable summary, not a backup. For moving data between devices, use an encrypted backup.

## Choose and preview

- **Month**: defaults to the last completed month. The current month is allowed and runs through today.
- **Accounts**: all accounts, or any set of them, archived ones included.
- **Include**: the summary and transfers are always printed. Categories, per-account totals and the
  transaction table can each be left out.
- **Preview**: the totals, transfers and counts shown on screen come from the same data the PDF is drawn from.
  Hide amounts blurs them here, but the saved PDF always has exact amounts.

## What the numbers mean

Only confirmed transactions count. Rows waiting for review, and duplicates, are left out and counted in a note.
Income, spending and categories match the Stats screen for the same dates:

- Spending is your share, after refunds, shared costs and debt repayments. The report shows the amount
  taken out so the stored purchase and the reported figure can be reconciled.
- Debt money you borrowed or lent is neither income nor spending.
- A transfer between your accounts is never income or spending. Its fee is spending, charged to the sending account.
- With only some accounts selected, a transfer between two selected accounts is "moved between selected accounts".
  A transfer with one end outside the selection is "transferred out of" or "into" the selection.
- Amounts are exact centavos. Nothing is rounded.

The transaction table lists date, title, category, account and amount, oldest first. It stops after 5,000 rows;
the PDF says so, and the totals still count every row.

## Import a report back

Import transactions also accepts a report PDF saved from Notifly. Only that layout is read; any other PDF,
an edited one or one without the transaction table is refused. Choose the account for each name in the file,
and the same preview, review and undo steps as a CSV apply. Rows match existing transactions on date,
amount, merchant, account and currency, since a report carries no reference. Transfers, their fees and rows
with text cut off by the report's ellipsis are left out and listed. The PDF is read in memory and not kept.

## Privacy

The PDF is plaintext. Anyone who has the file can read the amounts, titles, categories and account names it lists.
It never includes notes, tags, source apps, notification text or images. Saving asks you to confirm, choose a
location with Android's file picker, then enter your PIN when one is set. Notifly does not keep a copy and has no
share sheet for it. Demo mode disables the report.
