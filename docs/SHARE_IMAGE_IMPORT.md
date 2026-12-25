# Shared image import

The user shares one screenshot or receipt image from a bank or wallet app to
Notifly. Notifly reads the text on the device, offline, and turns it into a
transaction awaiting review through the same path notification captures use.

Loan statements take a different route: see [Loan image import](LOAN_IMAGE_IMPORT.md).
Still open: [Not done](#not-done).

## Decisions

| Topic | Decision |
|---|---|
| Images per share | One. Register `ACTION_SEND` with `image/*` only; no `SEND_MULTIPLE`. |
| OCR engine | Tesseract (Tesseract4Android 4.9.0, JitPack, restricted to that group). The English `tessdata_fast` model ships in the APK; an opt-in Settings switch ("Accurate text recognition") downloads `tessdata_best` (about 15 MB) from GitHub, pinned by commit and verified by SHA-256. No network traffic happens unless the user turns that switch on. |
| Engine boundary | OCR sits behind a `TextRecognizer` interface; rows, source rules, dates, parsing and recording work on `OcrLine` and know nothing of the engine. |
| What the parser sees | OCR text, rebuilt into visual rows, passed to the existing `ModelNotificationParser`. No language model; every amount must be traceable to text in the image. |
| Source app | Derived from several signals and taken only when they agree. Unknown is better than wrong. |
| Transaction date | From the text in the image. File timestamps are an upper bound, never the value when the image shows a date. |
| Share target | `MainActivity`, so the existing PIN/biometric lock and onboarding gate apply. No separate share activity. |

### Why Tesseract

ML Kit sent Google usage metrics that could not be turned off. That was the app's
only network traffic that was not opt-in. Tesseract runs fully offline and sends
nothing. It is slower (a few hundred ms per screenshot on the emulator, more on
slow phones), so a "Reading image…" snackbar shows meanwhile.

Tesseract reads from a file path, so `OcrModels` copies the bundled model to
`noBackupFilesDir/ocr/fast/` (size-checked) and the downloaded one lives in
`ocr/best/`. `TessBaseAPI` is not thread-safe, so each call makes its own engine
and recycles it. Both the library and the app module need
`androidResources.noCompress` for `traineddata`, or `openFd` fails in the packaged
app. `app/proguard-rules.pro` keeps the JNI classes because the AAR ships no rules.

## Rules this feature must keep

- **OCR text is as sensitive as a notification body.** Never log it, never send
  it to Sentry or sync. Store it in `RawCapture.body` only under "Keep raw text on
  device", and purge or redact it on the same schedule. Text that mentions a
  one-time password, PIN or verification code is never stored.
- **Never write the image to storage.** Decode in memory, run OCR, recycle the
  bitmap. Keep no URI or file path after reading. The one exception is a detected
  loan: its bitmap stays in memory (`ReviewImageStore`) for **Review loan** and is
  dropped when that review is saved or closed, another share replaces it, or the
  process ends. See `docs/LOAN_IMAGE_IMPORT.md`.
- **Drafts are `NEEDS_REVIEW`.** No amount means `Unrecognized`, which leaves
  the log's existing "Create transaction manually" path.
- **Don't repair OCR inside amounts** (O/0, S/5, l/1, comma/period). An amount
  that does not read cleanly is no amount.
- **Don't compute a missing field from the others.** For example, don't derive
  the amount as total minus fee.
- **Test data is synthetic.** No real screenshots, OCR output, amounts, account or
  reference numbers in the repo, this doc, or `KNOWN_ISSUES.md`. Record filename
  shapes as patterns (`paymaya_<epoch ms>`), not real names.

## Flow

```
Share sheet ─▶ MainActivity (ACTION_SEND, image/*)
  ─▶ SharedImageReader      validate URI, read metadata, decode downsampled bitmap
  ─▶ TextRecognizer         Tesseract → List<OcrLine>
  ─▶ OcrRows                group lines into visual rows → text
  ─▶ ShareSourceRules       provider / sender / filename / text → package or unknown
  ─▶ ReceiptDates           date from text, bounded by file time
  ─▶ SharedImageSource      parse, resolve account, fingerprint
  ─▶ CaptureRepository      recordDraft (NEEDS_REVIEW) or record (Unrecognized)
```

## Receiving the image

- `MainActivity` handles the share in `onCreate` only when `savedInstanceState == null`,
  and in `onNewIntent`, so rotation or process restore does not run the import again.
  The import runs in the activity's `ViewModel` scope: rotation neither cancels nor
  repeats it.
- The URI is hostile input, and a share waits for unlock and an explicit confirmation.
  Both controls are specified in [Security: Capture](agents/security.md#capture).
- The read grant lasts only while the receiving activity is alive, so the image and
  its metadata (`DISPLAY_NAME`, provider package, `getReferrer()`, MediaStore
  date-taken) are read at once on `Dispatchers.IO`.
- The bitmap is decoded downsampled to about 2000 px on the long side with
  `BitmapFactory` and `inSampleSize`: `ImageDecoder` needs API 28 and `minSdk` is 26.
- Demo mode refuses the share with "Switch off demo mode to import shared images".
- A share into a running process gets no system splash, so the launch animation
  starts at once. Without this the screen stayed blank.
- Sharing is the user's explicit action, so it is not gated by the allow-list.

## Reading and parsing

- `OcrRows` groups lines whose vertical extents overlap, sorts them left to right
  and joins each group into one line. `AmountContext` links direction words to an
  amount only within 10 words and 2 lines, so the label "Amount" and its value in
  another column must end up on one line.
- Inputs over the parser's 4,096-code-point limit stay `Unrecognized`. Don't
  truncate; truncation can drop the amount.
- Receipts are label/value forms (Amount, Fee, Total, Ref No., Date), unlike the
  notification sentences the classifier was trained on. `ReceiptParser` reads
  labeled rows first and returns null when no row is labeled, so sentence-shaped
  text still reaches the model. On five synthetic layouts (BPI, GCash, Maya,
  MariBank, UnionBank) the model rules alone parsed 2; with `ReceiptParser`, 5.
- Amount → amount; Fee → `feeMinor`; a lone Total → the total, with a reason saying
  the fee was not separated. Only transfers carry a fee: a transfer's fee fills the
  review form, an expense's fee is named in the reason and not counted. When capture
  pairs two transfer legs, the sending side's fee survives either arrival order
  (see [transfer recording](RECORDING_GUIDE.md#the-one-question)).
- Direction comes from receipt wording (sent, paid, received). Unclear stays LOW
  confidence.
- A value must fill the rest of its row; without a currency it needs centavos.
  Failed, pending or cancelled receipts and foreign currencies stay `Unrecognized`.
- The parser gets the derived app label, or `""` when unknown, never a placeholder.
  The log shows "Shared image" as the source when the app is unknown, and the reason
  text starts "From a shared image."
- Fingerprint, deduplicated through `RawCaptureDao.recordOnce`: the receipt's
  reference number with the source package, hashed, when found. A reference must
  contain a digit, so wording like "Reference number will follow" is not one.
  Otherwise a hash of the normalized OCR text. Never the filename or URI:
  UnionBank reuses `share.jpeg` for different receipts.
- Sharing the same image again is refused only while its draft or transaction exists.
  After that is deleted, or if nothing was recognized, the image is read again and
  gets a new log entry. Once the old log entry is cleared or expires, nothing shows
  whether the import is still in use, so the image stays refused.
- The result shows in a snackbar: parsed opens review, unrecognized opens the log
  entry, and a draft with no account opens Assign accounts.

## Source app and account

`resolveAccount` only suggests accounts whose `linkedApps` contain the source
package. A wrong package suggests a wrong account; an unknown package suggests
none and the draft asks "Choose an account".

| Signal | How | Strength |
|---|---|---|
| File owner | `resolveContentProvider(authority).packageName` | Strong when shared straight from the bank app; no other app can claim its authority. Says nothing for Gallery, Photos or Files. |
| Sender | `getReferrer()` | Hint only: the sender can set `EXTRA_REFERRER` to anything. `getLaunchedFromPackage()` (API 34) needs the sender to opt in; banks won't. |
| Filename | `DISPLAY_NAME` (may be missing) | Per pattern, below |
| Text in image | Bank or wallet names in OCR text | Medium: a GCash receipt for a transfer to BPI names BPI. Count only when exactly one appears or it agrees with another signal. |

Known filename shapes, kept as data in `ShareSourceRules` (adding a bank is one row):

| Pattern | Maps to | Time in name |
|---|---|---|
| `BPI_Saved_<MMddyyyy>` | BPI | Save date |
| `paymaya_<epoch ms>` | Maya | File creation, not the transaction |
| `Screenshot_<yyyyMMdd>_<HHmmss>_<AppLabel>` (Samsung) | Match `<AppLabel>` against installed app labels (`InstalledApps`) | Screenshot time |
| `ReactNative-snapshot-image<digits>.png` | Nothing alone: a common React Native screenshot library makes these for any React Native app (seen from MariBank) | None |
| `share.jpeg` (UnionBank, overwritten each time) | Nothing | None |

Decision rule: take a package only when the strongest available signal is
unambiguous and no other signal contradicts it. Otherwise unknown. The sender can
be forged, so it may only veto: a referrer that is another installed, non-relay
app makes the source unknown.

## Dates

- `ReceiptDates` parses dates and times printed on receipts (`Oct 5, 2026 3:47 PM`,
  `10/05/2026`, `05 Oct 2026`, with or without time).
- Image time is the Samsung filename time, Maya epoch, BPI date or MediaStore
  date-taken. It means "the payment happened at or before this": it fills a missing
  year, chooses month/day against day/month by the reading on or before it, and
  rejects a later OCR date as a misread.
- Fallback order: receipt date → image time → share time. When the date is not from
  the receipt, the reason says so, e.g. "No date on the image; using when the image
  was saved."

## Measurements

API 37 x86_64 emulator, five synthetic receipt layouts per style, `PSM_AUTO`, no
preprocessing. These are clean synthetic images; real screenshots with gradients
or compression may do worse.

| Style | fast: parsed, ms each | best: parsed, ms each |
|---|---|---|
| light | 5/5, 154 | 5/5, 340 |
| dark | 5/5, 137 | 5/5, 559 |
| banner | 5/5, 141 | 5/5, 502 |
| small (24 px) | 5/5, 112 | 5/5, 309 |

Size: the OCR library is 11.1 MB on arm64-v8a, 6.8 MB on armeabi-v7a and about
11.6 MB on each x86 ABI; models add 1.5 MB. Play delivers one ABI, so most phones
get about 12.6 MB. The universal GitHub APK carries all four ABIs: 46.5 MB with
Tesseract, 9.7 MB less than the ML Kit build it replaced.

## Not done

- Device check per bank app, shared directly and via Gallery: note what provider,
  sender and display name each gives, and record shapes only in the table above.
  The emulator had no bank apps.
- That the next share after the accurate-model download uses that model on a
  release build (`TesseractReceiptTest.downloadedAccurateModel` covers it in-process).
- Learned rules: remember provider or filename prefix → account after the user
  confirms a shared-image draft.
- `CapturedDraft` has no date-confidence field, so the reason text is the only
  flag. Highlighting the date in review needs a schema change and migration.
- Accept `text/plain` shares? Some apps share receipts as text; that skips OCR.
- Limit release ABIs? Dropping x86 and x86_64 (emulators, rare devices) would cut
  about 25 MB from the universal APK.
- iOS registers nothing for `SharedImageSource` until an iOS app exists. Rows,
  rules and dates live in `commonMain`, which leaves room for a Share Extension
  with Apple's on-device Vision OCR.

## Verification

```
./gradlew :shared:testDebugUnitTest :app:assembleDebug :app:assembleRelease :app:lintDebug
grep -rnE "Log\.|println" app/src shared/src
```

The `grep` must return nothing new. `TesseractReceiptTest` draws synthetic `[TEST]`
receipts and reads them through `TesseractTextRecognizer`, `OcrRows` and
`parseShared`; `OcrModelPackagingTest` fails when `traineddata` is compressed in the
packaged app.

Checked on an API 37 emulator on 2026-10-07 with `[TEST]` images shared from the
Files app: offline parse in airplane mode on a release (R8) build; lock screen
first with a PIN set; one capture after rotating mid-read and after sharing the
same image twice; an oversized image and a non-image sent as `image/*` rejected
with a message; a share in demo mode refused; the accurate-model switch failing
offline and downloading online.
