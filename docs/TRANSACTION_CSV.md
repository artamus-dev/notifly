# Transaction CSV

Use Settings → Your data → Export transactions to save a UTF-8 CSV with Android's file picker.
Use Import transactions to select that file or a [Budge export](#budge-import), then confirm the
import. Imported income and expense rows await review; they do not change the balance or enter
the sync queue until confirmed. Transfers between your own accounts are confirmed on import, like
any transfer you record. Imports append rows,
skip exact duplicates (ignoring local IDs, capture links, and review status), and never overwrite
existing transactions. The whole import commits together or rolls back. Unknown category names are added to their income or expense list during import,
and unknown tag names become new tags; a tag whose name matches ignoring case is reused.

This is a ledger export, not an app backup: notification bodies, capture logs, settings, PINs,
and local database IDs are excluded. Demo mode disables import/export.

New exports use these v4 headers in this order. Existing v1 files with the first twelve headers,
v2 files with the first sixteen and v3 files with the first seventeen are still accepted:

```csv
title,amount_minor,currency,type,status,category,occurred_at,created_at,source_app,note,from_app,to_app,account_name,account_type,to_account_name,to_account_type,fee_minor,tags
```

- `amount_minor`: positive integer minor units of the row's `currency`, e.g. `12345` means ₱123.45
  in `PHP`, ¥12,345 in `JPY` (no minor unit) and 12.345 in `KWD` (three digits). No decimals or separators.
- `currency`: a supported ISO 4217 code such as `PHP`, `USD`, `JPY` or `KWD`. Amounts are never
  converted or rescaled: a row imports only into an account with the same currency, and a transfer only
  between accounts that share one.
- `type`: `INCOME`, `EXPENSE`, or `TRANSFER`.
- `fee_minor`: transfer fee in minor units, `0` or more. Only `TRANSFER` rows may carry a nonzero
  fee; it is charged to the From account on top of the amount.
- `status`: `CONFIRMED` or `NEEDS_REVIEW`. Import ignores it: income and expense rows become
  `NEEDS_REVIEW` and transfers `CONFIRMED`.
- `title` and `category`: nonblank text.
- Dates: ISO 8601 instants, e.g. `2026-10-01T12:00:00Z`, at millisecond precision.
- Account columns: portable account names and `BANK`, `CARD`, or `WALLET` types. Account IDs and account balances are excluded. Import preview matches unique active accounts or asks you to select them; transfers require distinct From and To accounts.
- App columns: optional package names. `note` is optional user-entered text.
- `tags`: optional tag names separated by `|`, e.g. `Japan trip|Work`. Each name is 1–40 characters and cannot
  contain `|`. A skipped duplicate row adds no tags to the existing transaction.

Quoted commas, quotes, and newlines, CRLF, and a UTF-8 BOM are supported. A leading apostrophe
protects exported spreadsheet formula cells and is decoded on import. Files are limited to
5 million characters and 10,000 transaction rows. Invalid files add no transactions.

## Bank CSV with column mapping

Other bank files import by choosing the date, description and amount columns. Amounts are read in
the target account's currency: plain decimals with at most as many fractional digits as that
currency's minor unit (none for `JPY`, three for `KWD`), an optional leading ISO code such as `USD `
(and `₱` for `PHP`), thousands commas, and `-12.00` or `(12.00)` for money out. Finer amounts and a
different currency's code make the row unreadable; nothing is rounded.

## Budge import

Import also accepts an unedited Budge CSV export (format version 1, `PHP` only), with its `###`-separated
metadata, transactions and accounts sections; the goals section is ignored. Income and expense
rows import for review.
Zero-amount rows are skipped rather than given a value, and unpaid rows carry `Unpaid` in the note.
A matching `Transfer to … (Out)` and `(In)` pair becomes one transfer, confirmed like any other;
an Out amount larger than its In by up to ₱100 records the gap as the transfer fee. A transfer row
with no partner stays the expense or income it was exported as.

File access uses Android's [Storage Access Framework](https://developer.android.com/training/data-storage/shared/documents-files)
and requires no storage permission. iOS file import/export is unavailable until an iOS app exists.
