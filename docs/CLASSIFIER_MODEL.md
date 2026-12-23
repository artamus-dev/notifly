# Bundled notification classifier

Android capture runs `ModelNotificationParser` on the service's IO dispatcher.
It loads `shared/src/main/assets/notification_model.json` lazily once,
then classifies the installed app's display label plus notification title/text.
Package names are the fallback when Android cannot resolve a label. Both are
observed input; derived amounts, categories and transaction types are not features.

The asset is not committed. `tools/fetch_model.sh` downloads it from a release
of the private `artamus-dev/notifly-model` repo and checks its SHA-256. CI uses the
`NOTIFLY_MODEL_TOKEN` secret, a fine-grained PAT with read-only contents access
to that repo. Same-repo PR workflows can read that token, so only collaborators
with push access are trusted with it; fork PRs never receive it. Builds without the asset (forks, Dependabot) use the rules alone
and skip only the three model-dependent tests in `ModelNotificationParserTest`.
Release builds fail without it.

The asset is a 122,777-byte, format-version-3 export (release `2026-10-20`) from
the `notifly-model` training project: character 3–5 gram TF-IDF and logistic regression with int8
weights. Kotlin performs inference using Android's built-in JSON support and
standard math. No network, downloaded model, GPU or extra ML runtime is needed.
The GPU is used only by the training project. Amount and account/reference digit
runs are normalized for classification; money is extracted from the original text
using exact `Long` minor units.

## Capture behavior

- Predictions at or above the bundled 0.8 threshold suggest income or expense.
  Confident `other` notifications are recorded as unrecognized without creating
  a transaction. An uncertain prediction uses the existing rules with low
  direction confidence; missing amounts still create no transaction.
- PHP, peso-sign, `P` amounts and explicit paid/received/sent GCash amounts are
  supported. The supplied currencyless Mari Loan paid/due and SLoan due templates
  also establish PHP; arbitrary account digits and references remain unsupported.
  Unsupported currencies, sub-cent amounts, overflow, failed/pending
  payments and inputs longer than 4,096 Unicode code points are unrecognized.
- Whole-word evidence is scoped to fewer than ten intervening words and at most
  two physical lines from the amount. `Holdings`, `withholding`, `unpaid` and
  `unreceived` do not match `hold`, `paid` or `received`. Training and inference
  use the same amount window. Transaction probability decreases with word/line
  distance; nearby balance, price/promotion and incomplete-payment notices are
  rejected, as is future debit wording (`will be deducted`). An amount with no
  nearby direction word keeps at most 0.5 direction probability, so it falls back
  to the rules instead of being confidently `other`. Version 3 appends `qqin`/`qqout`
  tokens for "X paid you" / "you paid X" wording, which character n-grams
  cannot separate. Completed refunds for earlier rejected payments remain income; failed
  refunds and ambiguous completion statuses are rejected. A distant email footer
  cannot establish an incoming payment.
- `PHP10000.00` remains 10,000 pesos. `400K` becomes 400,000, `20k` becomes
  20,000 and `1.25k` becomes 1,250 using exact minor-unit arithmetic. Bare compact
  amounts require nearby transaction evidence and assume PHP. `400KB`, `20km`,
  malformed amounts and overflow cannot be partially parsed into smaller amounts.
- Receipts/invoices suggest expenses with low direction confidence and require
  settlement review. Explicit incoming payment wording still suggests income.
  Several plausible amounts also lower amount confidence; a nearby balance is
  excluded before transaction amount selection.
- Unpaid statements and loan reminders can fall back to a low-confidence bill
  suggestion even when the direction model predicts `other`. Existing dated bill
  capture runs first. A paid loan uses the repayment amount, excluding the trailing
  bare remaining amount due. Amountless transfers remain unrecognized.
- Transfer ownership cannot be established by the model. Existing finance-app
  counterparty and own-account hints still flag likely transfers for review;
  existing capture deduplication and transfer-leg pairing are retained.
- Captured transactions always have `NEEDS_REVIEW` status and do not change the
  confirmed balance. The user must check the account, amount and direction.
- App account estimates and the existing category editor are retained. This port
  does not add configurable account aliases or automatic custom category matching.
- The allow-list is checked before reading notification content. Any allow-listed
  app can be classified, including apps not marked as financial. Notification
  bodies stay local and follow the existing optional retention policy.

## Notification identifiers

After the allow-list check, capture extracts explicitly labeled reference, transaction, and order
IDs/numbers/codes from the original notification title/body, before bill detection or model early
returns. This is a deterministic Kotlin parser extension and needs no model retraining.

`RawCapture`, `CapturedDraft`, and `Transaction` expose nullable typed `identifiers`. Room migration
21 → 22 adds nullable text columns; existing records remain null. Original case, leading zeros,
and internal `.`, `_`, `/`, and `-` punctuation are preserved. Values are bounded to 1–128 ASCII
letters/digits with optional internal punctuation. Missing, masked, malformed, and ambiguous
values are skipped. Repeated identical type/value pairs collapse in original notification order.
Account/card, tracking, and invoice numbers are excluded when carrying only their own labels.

Standalone, case-insensitive `OTP` or `PIN` cues, including `one time pin` and `one-time PIN`,
reject the entire identifier collection. Spelled-out one-time passwords and verification-code
notices also reject extraction. Substrings such as `shopping` do not trigger rejection.
Raw-text retention uses a wider check, `mentionsSecret`: when it matches, the body is not stored.

Identifiers survive raw-body redaction. Amountless/order-only notifications remain captures with
no invented transaction and follow the existing capture retention (30 days unless changed). Identifiers on
transactions and pending drafts persist independently of the capture log. Transfer merging unions
both legs' identifiers; draft confirmation and transaction edits retain them.

Transaction details and expanded source/capture details show typed values. Transaction search
matches identifier values case-insensitively. Identifiers remain device-local: existing sync and
CSV exports omit them. They are metadata for display/search, not uniqueness keys for deduplication
or order/payment matching. Existing transaction creation and amount/classification rules remain
unchanged. Existing records are not backfilled automatically.

## Accuracy and updates

This is a prototype (`demo_only: true`), trained with synthetic examples and a
small manually verified sample. Its threshold is not a guarantee of accuracy;
held-out prototype scores do not establish performance on other apps or wording.
Ownership and custom categories still require user configuration or review.

To update, retrain/export in `notifly-model`, publish the JSON as a new release
asset there, bump `VERSION` and `SHA256` in `tools/fetch_model.sh` and port any
runtime format changes to `NotificationClassifier.kt`. Keep the Kotlin runtime
and shared `AmountContext.kt` helper in agreement with `classifier.py` and
`amount_context.py`; the Android tests include Python reference
probabilities, numeric invariance, filtering, rule fallback and a capture-to-Room
check that verifies review status, zero confirmed balance, privacy and deduplication.
`shared/src/androidUnitTest/resources/notifications.regression.json` replays the
82 regression cases, retaining the existing 62 cases and adding the six October
loan/cashback screenshots plus nine guards from the training project, a bare-amount footer guard
and four version-3 cue/agency guards. Related
training templates exist; passing these checks
demonstrates regression behavior, not accuracy on unseen notifications.

Run `./gradlew :shared:testDebugUnitTest :app:assembleDebug` after an update.
`allTests` also includes the declared iOS targets; existing iOS compilation errors
are independent of this Android-only classifier.

