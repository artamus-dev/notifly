# Loan image import

Share a loan statement to Notifly to open **Review loan**. Inspect every term,
complete missing required fields, then choose **Save debt**. Loan terms stay unsaved
until then. Explicitly paid amounts also create expense drafts in **Assign accounts**;
they need account/date review and confirmation before affecting balances. A debt
itself never moves the headline balance; prior payments and confirmed payment links
determine its progress.

## Terms and review

`LoanParser` reads labeled rows after `OcrRows` reconstructs their visual order.
`LoanDraft` keeps missing values nullable. `LoanReview` seeds the existing debt
editor and its saved-draft restoration; the existing repository validates saves.

- Principal, total payable, monthly payment, payment count, prior payments and
  one-off fees populate existing debt fields when read.
- Start dates, the current due date, each printed repayment's amount/date/status,
  individual charges and printed interest rates remain in the editable debt note.
  Account and loan identifiers are not extracted.
- A complete, uniquely numbered schedule supplies an exact sum and the sum of
  explicitly paid rows. A partial schedule supplies neither. An imported loan
  without a printed total or complete schedule requires the user to enter its total.
- The existing fixed monthly schedule supports an adjusted final payment. Its exact
  total survives save, reopen, payment entry and schedule display.
- Current due dates may be in the future. They use the printed year and are not
  bounded by screenshot time, unlike receipt transaction dates. A current due date
  does not establish the first installment date; missing first dates require selection.
- Currency and money must read cleanly. Malformed or conflicting amounts stay
  missing; amounts are never repaired or reconstructed as total minus fees.
- Printed totals are checked against their printed parts when all of them were read.
  A complete schedule must equal principal + total interest, with or without the
  admin/processing fees, and no single installment, even in a partial schedule, may
  exceed that sum. A charge breakdown must equal **Total Amount Due**.
  **Amount Paid** must not exceed its "out of" total. On a mismatch, every amount in
  that check stays missing for review, because OCR can misread `₱` as a leading `1`
  and the image does not show which value was misread. Dates, counts, rates and
  amounts outside the check are kept.
- Only a passing equality check verifies an amount. Bound checks (a partial-schedule
  row below the whole loan, **Amount Paid** within its total) catch only large misreads
  and verify nothing. `LoanDraft.verified` and `verifiedFees` list what was confirmed;
  `contradictions` keeps each failed check with the values as read.
- **Review loan** shows each contradictory total once, with those values, so the person
  can find the misread row. The values are never used to fill a field.
- Every pre-filled amount or payment count that is not verified reads "Not checked
  against a printed total" and offers **Matches image**. **Save debt** stays blocked
  until each visible one is confirmed or its value is changed; reformatting the same
  value does not count. Unverified note lines carry the same words. KI-033 (resolved)
  records the original gap.
- **View image** opens the shared image in a full-screen zoom view. The image stays in
  memory only (`ReviewImageStore`) while its review is open, including a trip to
  **Review paid payments**. Saving, closing the review, a new share or process death
  drops it; a restored review then asks the person to share the image again.

### SLoan

Reference: the user-supplied Shopee loan-details screenshot, named **SLoan** for
verification. The screen does not print the product name; the Shopee source/filename
hint supplies it. With no product or source hint, the editable name is `Loan`.

Coverage: original loan amount, start date, tenure, separate admin/processing fees,
total interest, monthly rates, and the complete dated paid/unpaid repayment schedule.
The final repayment differs by one cent; the complete schedule's exact sum is kept.

### GLoan

Reference: the user-supplied GCash charge-breakdown screenshot, named **GLoan**.

Coverage: lender, current due date, payment due, current payment's principal and
interest, penalties, previous balance, amount already paid, total payable, payment
count and both printed interest rates. Rates retain their distinct labels.

**Original principal and the first installment date are not shown.** The charge
breakdown's `Principal Amount` belongs to the current payment; it is retained in
the note and does not fill `Amount borrowed`. Review requires the original principal
and first date from the user's loan documents. Neither is inferred from paid counts.

## Paid payment drafts

Choose **Review paid payments** in the loan editor to open the existing account
assignment/review flow. Open a draft to correct it and choose the paying account;
confirm only after checking the date, amount and duplicates. The trash action in
Assign accounts discards a draft without creating a transaction.

- SLoan: each readable row explicitly marked **Paid** creates one draft. Unpaid or
  unknown-status rows create none. A due date is a suggested date, labeled as
  unverified; it does not prove when the payment happened.
- GLoan: this reference shows only an aggregate **Amount Paid**. It creates one
  clearly labeled summary draft, preserving that total. No individual monthly
  transactions or historical dates are invented. Image/share time is a placeholder.
- Readable paid rows take precedence over an aggregate total. Charges are not added
  again to the paid amount. Missing, zero and negative paid amounts create no drafts.
- Paying accounts remain unassigned; a lender/loan account is not a debit account.
  Historical drafts have no transfer leg, so they cannot auto-pair and confirm as
  own-account transfers. Their captures are `NEEDS_REVIEW`.
- The debt's suggested **Already paid** value stays intact; it remains blank when
  the historical total is unknown. Payment drafts stay unlinked after confirmation.
  If Already paid includes a payment, subtract that amount before linking it.
  Otherwise, link the confirmed payment or add its amount to Already paid, once only.
- Existing ledger transactions are left for the user to compare and delete as
  needed. Replaying the exact image uses existing capture reservations and creates
  no duplicate drafts, including after discarding a draft.

`LoanPayments` maps the parsed evidence and writes through `CaptureRepository.recordDraft`.
Capture reasons appear in the transaction's review card, including with raw-text
retention off. The OCR body follows the existing on-device retention policy.

## OCR path

The normal Tesseract pass detects loan wording. Loan images then use the bundled
`tessdata_fast` model with sparse-text segmentation and up to 3× enlargement,
capped at 18 million pixels. Returned line coordinates remain in input-image space.
The enlarged bitmap is recycled; both passes stay on-device.

This loan pass also runs with **Accurate text recognition** enabled. Direct
`tessdata_best` trials misread peso glyphs in these references, while the enlarged
bundled pass read the checked fields correctly. Ordinary receipt recognition keeps
its existing model selection and segmentation. No model/dependency upgrade is needed.

## Verification

Last verified **2026-10-22** at commit `c793371e` on an Android 17 x86_64 emulator, debug
build. These runs cover the supplied layouts, not every lender screen. Physical hardware,
release/R8 and the full share-sheet/PIN flow were not repeated for loan layouts.

- **SLoan:** 34 of 34 expected fields matched the supplied Shopee image: 26 term fields
  plus eight paid-draft checks, including the paid installment amount, unassigned account
  and unverified date.
- **GLoan:** 25 of 25 matched the supplied GCash image: 17 term fields plus eight
  paid-draft checks, including the exact paid-total summary and placeholder date. The
  original principal and first installment date stayed missing; the image does not show them.
- Both passed with accurate OCR off and on through the production
  `TesseractTextRecognizer → OcrRows → LoanParser` path (118 checks, two completed runs).
  The loan pass used the bundled model in both settings; this is not a claim that raw
  `tessdata_best` reads them correctly.
- Synthetic Android checks cover loan OCR, receipt OCR with both models, and SLoan/GLoan
  review in light and dark themes. Editor tests verify review-before-save, missing-term
  validation, saved-draft restoration, no transaction writes during debt save, exact totals
  on reopen and the adjusted final payment.
- Paid-draft checks cover database persistence, unchanged balances before confirmation,
  account/date warnings, confirmation without debt links, discard, replay after discard and
  the saved review shortcut. Private images exercise the draft mapping; database writes and
  confirmation use isolated synthetic data.

### OCR confidence

Tesseract line confidence is not read by any app code. Label and date lines score 0.94–0.97.
Most low-confidence lines (0.00–0.78) are `₱`-prefixed values: the SLoan fees and installment
rows and GLoan's Total Amount Due. Not all are, though: GLoan's `₱` Amount Paid line scores 0.95.
`₱` is not in the `eng` character set, so it is read as `P`, `F` or `?`, dropped, or, at native
scale, read as the digit `1`. That last case is a wrong amount; the 3× pass avoids it on these
references. Glyph size also matters: both headline amounts already have large glyphs and score
near 0.00 after 3× enlargement, versus up to 0.60 at native scale.

An on-device matrix tried scale 1–3×, sparse against automatic segmentation, grayscale,
dark-band inversion, fixed 300 DPI, `tessdata_best`, and digit-preserving re-reads of
low-confidence lines. Every variant that raised confidence lost fields on at least one image.
`tessdata_best` reads `₱` as `£`/`¥` and GLoan's progress bar as `€`/`$`, so the
foreign-currency guard rejects the draft. The shipped settings are the only all-correct
configuration. A real confidence gain needs a model trained with `₱`. Instead, `LoanParser`
cross-checks printed totals (see [Terms and review](#terms-and-review)): where a check
applies, a `₱`→`1` misread becomes a missing value rather than a wrong one.

### Private references

No reference images or financial values are checked in; the per-field table with values
stays in the private reference directory.

Private references and expectation files belong outside tracked source. The opt-in
`LoanReferenceOcrTest` reads `SLoan.jpg` / `GLoan.jpg` and matching JSON field maps from
the test package's external-files `loan-reference` directory. Its field mapping is
the test's `values()` function. Assertions report mismatched field names, never values
or raw OCR. Ordinary automated coverage uses synthetic `[TEST]` data.

The expectation JSONs persist outside any checkout in `~/.notifly-private/loan-reference/`,
so runs never re-derive them by hand. Push the user-supplied images plus those JSONs to
`/sdcard/Android/data/ph.notifly.shared.test/files/loan-reference/`; after the run remove
all four from the device and keep the local JSONs. When a layout changes, update the JSON
only after confirming the new value against the image.

Run private references on an unused, explicitly selected emulator after building
and installing the shared debug test APK. First [claim the emulator](agents/workflow.md#device-verification-and-evidence),
set `NOTIFLY_DEVICE_SESSION`, and use the verified claim's transport ID (`adb -t TRANSPORT`)
for direct ADB commands:

```powershell
adb -t TRANSPORT shell am instrument -w -r -e class ph.notifly.LoanReferenceOcrTest -e loanReferences true ph.notifly.shared.test/androidx.test.runner.AndroidJUnitRunner
adb -t TRANSPORT shell am instrument -w -r -e class ph.notifly.LoanReferenceOcrTest -e loanReferences true -e accurate true ph.notifly.shared.test/androidx.test.runner.AndroidJUnitRunner
```

The second command downloads the pinned accurate model through `OcrModels` and
removes it afterwards. Use the isolated test package, not the user's app storage.
Validate completed test records; adb's exit code alone does not prove success.
The synthetic OCR and light/dark review tests run through `tools/run_android_checks.py`
with selectors `ph.notifly.TesseractLoanTest` and `ph.notifly.ui.LoanReviewUiTest`.
