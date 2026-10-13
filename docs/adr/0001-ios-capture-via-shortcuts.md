---
status: accepted
---

# iOS captures transactions through Shortcuts automations

iOS has no API for reading other apps' notifications, so the iOS app captures
text that a Shortcuts personal automation hands it (Message trigger for bank
SMS, Email trigger for Apple Mail). The automation can run immediately, without
a confirmation prompt. It calls `LogTextIntent` (`iosApp/Sources`), and
`ShortcutCapture` (`shared/src/iosMain`) parses the text on the device with the
shared `NotificationParser`. Results are recorded through `CaptureRepository`
as NEEDS_REVIEW drafts, the same path Android uses. We picked this over a bank
aggregator (text would leave the device) and manual entry only (no automation).

## Considered options

- **Bank aggregator:** rejected. Account data would pass through a third party.
- **File or statement import:** still possible later. It is batch only, not live.
- **Manual entry only:** always available. This option adds automation on top of it.

## Consequences

- `IosTransactionSource` stays unavailable. It describes notification
  listening, which iOS still cannot do.
- There is no allow-list on iOS. The user scopes each automation to a sender or
  keyword when creating it, and the app cannot create or inspect automations.
- Push-only apps cannot be captured (KI-024). Drafts carry no account because
  account linking matches Android package names (KI-025).
- Captured text stays on the device and in memory. It is stored only in the
  local capture log, with the same retention as Android, and is never logged.
- Parsing is rules only. Android adds a "model confidence is low" note to drafts
  when the classifier is unsure; iOS drafts do not carry that note yet.
- The iOS UI is the shared Compose app hosted in SwiftUI. `iosApp/project.yml`
  is an XcodeGen spec, so no `.pbxproj` is committed.

## Follow-ups (KI-026)

- **Classifier:** `NotificationClassifier` is plain Kotlin apart from
  `org.json`. Move it to `commonMain` with a multiplatform JSON parser, and
  bundle `notification_model.json`, fetched by `tools/fetch_model.sh`, in the
  iOS app.
- **Receipt OCR:** use Apple Vision (`VNRecognizeTextRequest`) on the device,
  map its output to `OcrLine`, and feed the shared `ReceiptParser`. Until then,
  the Shortcuts "Extract Text from Image" action works as a stopgap.
- **Wallet Transaction trigger:** add an intent that takes the amount and
  merchant directly, so no parsing is needed.
