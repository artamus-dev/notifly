# Shared image import — plan

Status: **Phases A–G implemented 2026-10-07.** Decisions recorded 2026-10-05.
Checked on an API 37 emulator with synthetic `[TEST]` images shared from the Files
app (see [Verification](#verification)).

Not done: per-bank-app device checks (no bank apps on the test emulator, and the
physical test phone was locked), and Phase D's learned rules (later, with Phase 9).

The user shares one screenshot or receipt image from a bank or wallet app to
Notifly. Notifly reads the text on the device, offline, and turns it into a
transaction awaiting review through the same path notification captures use.

Rules in `CLAUDE.md` apply in full. This plan only adds what is specific to
images.

## Decisions

| Topic | Decision |
|---|---|
| Images per share | One. Register `ACTION_SEND` with `image/*` only; no `SEND_MULTIPLE`. |
| OCR engine | ML Kit Text Recognition v2 with the **bundled** model (`com.google.mlkit:text-recognition`, 16.0.1 when researched). Not the Play Services variant: it downloads its model and needs Google Play services. |
| Engine boundary | OCR sits behind a `TextRecognizer` interface so Tesseract can replace ML Kit later. See [Switching to Tesseract](#switching-to-tesseract). |
| What the parser sees | OCR text, rebuilt into visual rows, passed to the existing `ModelNotificationParser`. No language model; every amount must be traceable to text in the image. |
| Source app | Derived from several signals and taken only when they agree. Unknown is better than wrong. |
| Transaction date | From the text in the image. File timestamps are an upper bound, never the value when the image shows a date. |
| Share target | `MainActivity`, so the existing PIN/biometric lock and onboarding gate apply. No separate share activity. |

### Why ML Kit now, and the cost

ML Kit's bundled model works offline from install, is fast (a few hundred ms),
reads coloured and dark-mode bank screens well and returns lines with positions
and confidence. It adds about 4 MB per CPU architecture; Play delivers one.

The cost: per the [ML Kit terms](https://developers.google.com/ml-kit/terms),
images and recognised text never leave the device, but ML Kit sends Google
usage metrics and may download updates, with no opt-out. This is the app's
first network traffic that is not opt-in (Sentry is opt-in). It must be
disclosed in `docs/PRIVACY.md` and the Play data-safety form. If that becomes
unacceptable, switch to Tesseract.

## Rules this feature must keep

- **OCR text is as sensitive as a notification body.** Never log it, never send
  it to Sentry or sync. Store it in `RawCapture.body` only under "Keep raw text on
  device", and purge or redact it on the same schedule.
- **Never write the image to storage.** Decode in memory, run OCR, recycle the
  bitmap. Keep no URI or file path after reading.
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
  ─▶ TextRecognizer         ML Kit today, Tesseract later → List<OcrLine>
  ─▶ OcrRows                group lines into visual rows → text
  ─▶ ShareSourceRules       provider / sender / filename / text → package or unknown
  ─▶ ReceiptDates           date from text, bounded by file time
  ─▶ SharedImageSource      parse, resolve account, fingerprint
  ─▶ CaptureRepository      recordDraft (NEEDS_REVIEW) or record (Unrecognized)
```

## Files

| File | Source set | Change |
|---|---|---|
| `app/src/main/AndroidManifest.xml` | app | `ACTION_SEND` + `image/*` filter on `MainActivity` |
| `app/.../MainActivity.kt` | app | Handle the share in `onCreate` and `onNewIntent` |
| `shared/.../domain/source/SharedImage.kt` | commonMain | Pure models: `OcrLine(text, left, top, right, bottom, confidence 0–1)`, `SharedImageMeta(displayName, providerPackage, referrerPackage, imageTimeMillis)` |
| `shared/.../domain/source/SharedImageSource.kt` | commonMain | Capture interface for images, beside `TransactionSource` |
| `shared/.../data/share/OcrRows.kt` | commonMain | Row rebuilding |
| `shared/.../data/share/ShareSourceRules.kt` | commonMain | Source-app signal rules as data, plus the decision rule |
| `shared/.../data/share/ReceiptDates.kt` | commonMain | Date extraction with the upper bound |
| `shared/.../data/share/SharedImageReader.kt` | androidMain | URI checks, metadata, bitmap decode |
| `shared/.../data/share/TextRecognizer.kt` | androidMain | Interface and `MlKitTextRecognizer` |
| `shared/.../domain/source/AndroidSharedImageSource.kt` | androidMain | Mirrors `NotificationTransactionSource.capture` (`NotificationTransactionSource.kt:49`) |
| `shared/.../di/Modules.android.kt` | androidMain | Register reader, recognizer and source |
| `gradle/libs.versions.toml`, `shared/build.gradle.kts` | build | ML Kit in `androidMain` only |
| `CLAUDE.md` | docs | Platform boundary names `SharedImageSource` as the second capture seam |
| `docs/PRIVACY.md`, `docs/PLAY_STORE.md` | docs | ML Kit metrics and image handling |

iOS does not implement `SharedImageSource`. Its Share Extension
(`iosApp/ShareExtension`) runs Apple's on-device Vision OCR and passes the lines
to `IosCapture.captureImage`, which reuses `OcrRows`, `ReceiptDates` and
`ReceiptParser` from `commonMain`. It does not yet infer the source app, the image
time or the account; see ADR 0001 and KI-026.

## Phase A — Receive and read the image

- [x] Add the intent filter to `MainActivity`:
      `SEND`, category `DEFAULT`, `mimeType="image/*"`.
- [x] Handle the share in `onCreate` only when `savedInstanceState == null`
      (same guard as `launchRoute`, `MainActivity.kt:131`) and in `onNewIntent`.
      Rotation or process restore must not run the import again.
- [x] Read the URI with `IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)`.
      Read immediately on `Dispatchers.IO`: the read grant lasts only while
      the receiving activity is alive.
- [x] Treat the URI as hostile:
  - [x] Accept only `content://`.
  - [x] Reject any authority owned by Notifly itself.
  - [x] Check `contentResolver.getType(uri)` is `image/*`; ignore the sender's claim.
  - [x] Cap the byte size (e.g. 20 MB) and the decoded dimensions before allocating.
  - [x] Decode downsampled to about 2000 px on the long side. `BitmapFactory` with
        `inSampleSize`: `ImageDecoder` needs API 28 and `minSdk` is 26.
- [x] Read metadata for Phase D/E while the grant holds: `OpenableColumns.DISPLAY_NAME`,
      the provider package (`packageManager.resolveContentProvider(authority, 0)`),
      the sender (`getReferrer()`), and `MediaStore` date-taken when the provider is MediaStore.
- [x] Demo mode: refuse with "Switch off demo mode to import shared images",
      following the CSV import (`TransactionFiles.kt:58`).
- [x] Lock: a share starts a second `MainActivity` inside the sender's task.
      Verify on a device that it shows `LockScreen` when a PIN is set, and that
      no result (snackbar, review screen) shows before unlock. Recording the
      capture before unlock is fine; the notification listener does the same.
      Messages wait for unlock, and a PIN setting that has not loaded yet counts as locked.
- [x] The import runs in the activity's `ViewModel` scope, so rotation neither
      cancels nor repeats it; the result reaches the recreated activity.
- [x] A share into a running process gets no system splash, so the launch
      animation starts at once for shares. Without this the screen stayed blank.

## Phase B — OCR

- [x] Add `com.google.mlkit:text-recognition` to the version catalog and
      `androidMain`. Confirm the version resolves (catalog versions are unverified).
- [x] `TextRecognizer` interface: `suspend fun recognize(bitmap: Bitmap): List<OcrLine>`.
      Coordinates in bitmap pixels, confidence normalised to 0–1. Nothing
      engine-specific leaves the implementation.
- [x] `MlKitTextRecognizer` using `TextRecognizerOptions.DEFAULT_OPTIONS`; close the client.
- [x] `OcrRows`: group lines whose vertical extents overlap, sort left to right,
      and join each group into one line. `AmountContext` links direction words
      to an amount only within 10 words and 2 lines (`AmountContext.kt:3`), so
      the label "Amount" and its value in another column must end up on one line.
- [x] `commonTest` for `OcrRows` with hand-built coordinates: two columns,
      slight skew, a wrapped label, a header banner.
- [x] Inputs over the parser's 4,096-code-point limit stay `Unrecognized`
      (`ModelNotificationParser.kt:27`). Don't truncate; truncation can drop the amount.
- [x] `:app:assembleRelease` with R8, and a release-build device check that OCR still runs.
- [x] Record the APK size change in this doc. Release APK, measured against `master`
      at `d8abd79`:

      | APK | Before | After | Change |
      |---|---|---|---|
      | Universal (GitHub release asset) | 12.1 MB | 54.9 MB | +42.8 MB |
      | arm64-v8a OCR library and models (what Play delivers to most phones) | — | 12.6 MB | +12.6 MB |

      The OCR library is 11.1 MB on arm64-v8a, 6.8 MB on armeabi-v7a and about
      11.6 MB on each x86 ABI; models add 1.5 MB. The "about 4 MB" estimate above
      was low. See [Open questions](#open-questions).

## Phase C — Parse and record (MVP ends here)

- [x] `AndroidSharedImageSource.capture(text, meta)`, modelled on
      `NotificationTransactionSource.capture`:
  - [x] Pass the derived app label to the parser, or `""` when unknown, never a
        placeholder. The classifier input is `"<label>: <text>"`
        (`NotificationClassifier.kt:73`).
  - [x] Show "Shared image" as the log's source label when the app is unknown.
  - [x] Parsed → `captures.recordDraft`; Unrecognized → `captures.record`.
  - [x] Reason text starts "From a shared image."
- [x] Fingerprint (dedupe goes through `recordOnce`, `RawCaptureDao.kt:25`):
  - [x] The receipt's reference number with the source package, hashed, when found.
        It must contain a digit, so wording like "Reference number will follow" is not one.
  - [x] Otherwise a hash of the normalised OCR text.
  - [x] Never the filename or URI: UnionBank reuses `share.jpeg` for different receipts.
- [x] Report the result in the app's snackbar: parsed → open review; unrecognized → open the log entry.
      A draft with no account opens Assign accounts, since it is not a transaction yet.
- [x] Not gated by the allow-list: sharing is the user's explicit action.
- [x] Synthetic `[TEST]` receipt texts, one per known layout (BPI, GCash, Maya,
      MariBank, UnionBank), in `androidUnitTest`. Record how many parse.
      Don't change parser behaviour to make existing tests pass.
      Rules-only: 2 of 5. With Phase F's receipt rows in front: 5 of 5.
- [x] `grep -rnE "Log\.|println" app/src shared/src` returns nothing new.

## Phase D — Source app and account

`resolveAccount` only suggests accounts whose `linkedApps` contain the source
package (`Account.kt:62`). A wrong package suggests a wrong account; an unknown
package suggests none and the draft asks "Choose an account".

| Signal | How | Strength |
|---|---|---|
| File owner | `resolveContentProvider(authority).packageName` | Strong when shared straight from the bank app; no other app can claim its authority. Says nothing for Gallery, Photos or Files. |
| Sender | `getReferrer()` | Hint only: the sender can set `EXTRA_REFERRER` to anything. `getLaunchedFromPackage()` (API 34) needs the sender to opt in; banks won't. |
| Filename | `DISPLAY_NAME` (may be missing) | Per pattern, below |
| Text in image | Bank or wallet names in OCR text | Medium: a GCash receipt for a transfer to BPI names BPI. Count only when exactly one appears or it agrees with another signal. |

Known filename shapes:

| Pattern | Maps to | Time in name |
|---|---|---|
| `BPI_Saved_<MMddyyyy>` | BPI | Save date |
| `paymaya_<epoch ms>` | Maya | File creation, not the transaction |
| `Screenshot_<yyyyMMdd>_<HHmmss>_<AppLabel>` (Samsung) | Match `<AppLabel>` against installed app labels (`InstalledApps`) | Screenshot time |
| `ReactNative-snapshot-image<digits>.png` | Nothing alone: a common React Native screenshot library makes these for any React Native app (seen from MariBank) | None |
| `share.jpeg` (UnionBank, overwritten each time) | Nothing | None |

- [x] `ShareSourceRules` as data: pattern → package or label. Adding a bank is one row.
- [x] Decision rule: take a package only when the strongest available signal is
      unambiguous and no other signal contradicts it. Otherwise unknown.
      The sender (`getReferrer()`) can be forged, so it may only veto: a referrer
      that is another installed, non-relay app makes the source unknown.
- [x] `commonTest` for each pattern, each conflict, and the "other bank named in
      the text" case.
- [ ] Device check per app, shared directly and via Gallery: note what provider,
      sender and display name each gives. Record shapes only in the table above.
- [ ] Later (with PLAN.md Phase 9 learned rules): remember provider or filename
      prefix → account after the user confirms a shared-image draft.

## Phase E — Dates

- [x] `ReceiptDates`: parse dates and times printed on receipts
      (`Oct 5, 2026 3:47 PM`, `10/05/2026`, `05 Oct 2026`, with or without time).
- [x] Image time = Samsung filename time, Maya epoch, BPI date, or MediaStore
      date-taken. Use it as "the payment happened at or before this":
  - [x] Fill a missing year.
  - [x] Choose month/day vs day/month by the reading on or before it.
  - [x] Reject an OCR date after it as a misread.
- [x] Fallback order: receipt date → image time → share time. When not from the
      receipt, the reason says so, e.g. "No date on the image; using when the image was saved."
- [x] `commonTest` for each format, ambiguity and fallback.
- [ ] Open: `CapturedDraft` has no date-confidence field, so the reason text is
      the only flag. Highlighting the date in review needs a schema change and migration.

## Phase F — Receipt rules (only if Phase C misses)

Receipts are label/value forms (Amount, Fee, Total, Ref No., Date), unlike the
notification sentences the classifier was trained on (`docs/CLASSIFIER_MODEL.md`).
Expect confident "other" or low confidence.

- [x] Choose one, based on the Phase C results (2 of 5): a small `ReceiptParser`
      in `commonMain` reading labelled rows, tried before the model parser. It returns
      null when no row is labelled, so sentence-shaped text still reaches the model.
      Retraining in `notifly-model` stays an option.
- [x] Amount → amount; Fee → `feeMinor` (`Transaction.kt:34`); only Total → the
      total, with a reason saying the fee was not separated. Only transfers carry a
      fee, so drafts gained `feeMinor` (schema 15) and a transfer's fee fills the
      review form. An expense's fee is named in the reason and not counted.
- [x] Direction from receipt wording (sent, paid, received). Unclear stays LOW confidence.
- [x] A value must fill the rest of its row; without a currency it needs centavos.
      Failed, pending or cancelled receipts and foreign currencies stay Unrecognized.

## Phase G — Docs and ship

- [x] `docs/PRIVACY.md`: shared images processed on-device and never stored; ML Kit usage metrics.
- [x] `docs/PLAY_STORE.md`: data-safety entry for ML Kit metrics.
- [x] `CLAUDE.md` platform boundary: `SharedImageSource` is the second capture seam.
- [x] `KNOWN_ISSUES.md`: shipped limitations, e.g. apps whose shares give no source signal.
- [x] ~~`docs/IMPLEMENTATION_STATUS.md` row; tick the PLAN.md phase.~~ Both were
      retired in #39; this doc is the status.

## Switching to Tesseract

Planned as a possible later swap, not a second engine shipped alongside ML Kit.

**Reasons to switch:**
- No network traffic that isn't opt-in becomes a hard rule.
- Distribution where proprietary Google libraries are not accepted (e.g. F-Droid).
- ML Kit terms, availability or the bundled model change.
- ML Kit fails on devices without Google Play services that matter to users.

**What changes:** only the `TextRecognizer` implementation, its dependency and
assets, and the privacy docs. Rows, source rules, dates, parsing and recording
work on `OcrLine` and stay untouched. Keep that boundary clean in Phase B.

**Tesseract notes** (Tesseract4Android, 4.9.0 when researched):
- Dependency from JitPack: add the repository in `settings.gradle.kts` and
  confirm the current version at the time.
- English language data in assets: `tessdata_fast` (about 4 MB) or
  `tessdata_best` (about 15 MB), copied to `filesDir/tessdata` on first use.
  Adds native libraries per CPU architecture.
- Preprocess: grayscale, upscale small text, invert dark-mode screens.
  Coloured banners hurt accuracy more than with ML Kit.
- Pick a page segmentation mode; "single uniform block" reads across rows and
  may make `OcrRows` grouping simpler. Keep `OcrRows` anyway.
- Map word boxes from its result iterator to `OcrLine`. Normalise confidence
  from 0–100 to 0–1.
- Slower (roughly 1–3 s per screenshot on mid-range phones): run on
  `Dispatchers.Default` and show progress.
- Release the native engine after each image.

**How to switch:**
- [ ] Compare both engines on the same inputs before switching.
      An `androidInstrumentedTest` that draws synthetic `[TEST]` receipts onto a
      bitmap (light, dark, coloured banner, small text) and runs each engine
      needs no real data. Compare parse rate and time.
- [ ] Replace the implementation in `Modules.android.kt`; remove the ML Kit dependency.
- [ ] Remove the ML Kit metrics text from `PRIVACY.md` and `PLAY_STORE.md`.
- [ ] Record the APK size change and the comparison here.

## Open questions

- Also accept `text/plain` shares? Some apps share receipts as text; that skips OCR entirely.
- Add a date-confidence field to drafts (Phase E)?
- ~~Receipt rules or retraining (Phase F)?~~ Receipt rules; see Phase F.
- Limit release ABIs? The universal GitHub APK grows by 42.8 MB. Dropping x86 and
  x86_64 (emulators, rare devices) would save about 25 MB of it; Play already
  delivers one ABI per device.

## Verification

```
./gradlew :shared:testDebugUnitTest :shared:allTests
./gradlew :app:assembleDebug :app:assembleRelease :app:lintDebug
git diff --check
grep -rnE "Log\.|println" app/src shared/src
```

On a device, using `[TEST]` data and deleting it afterwards:

Run 2026-10-07 on an API 37 tablet emulator, sharing from the Files app:

- [x] Airplane mode: share a synthetic receipt; it parses. This proves offline.
- [ ] Each bank app, shared directly and via Gallery.
- [x] PIN set: lock screen first, nothing visible before unlock.
- [x] Rotate while reading: one capture, not two.
- [x] Share the same image twice: one capture.
- [x] Very large image and a non-image file sent as `image/*`: rejected with a
      message, no crash. A `file://` URI is refused by the scheme check before any
      read; the share sheet cannot send one, so it was not run on a device.
- [x] Demo mode on, share delivered to the running activity: refused with a message.
- [x] Release build (R8): OCR runs and drafts the synthetic receipt.
