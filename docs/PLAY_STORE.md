# Play Store submission notes

## Notification access disclosure

Notifly uses notification access to identify payments from financial apps explicitly
selected by the user. It extracts the amount, merchant, and payment direction on the
device. Captured income and expenses require review; transfers between the user's
own accounts are the exception. The capture feature does not upload raw text.
Permission can be declined or revoked without losing manual-entry functionality.

Show this disclosure before opening Android's notification-access settings. Record
a demonstration of granting access, selecting an app, receiving a payment alert,
reviewing the draft, disabling capture, and deleting the log.

## Package visibility justification

The allow-list picker needs installed application labels and package identifiers so
the user can choose any payment-producing app, including regional banks and wallets.
The list stays on the device and is not used for advertising or profiling.
The same visibility lets the shared-image reader resolve the content provider of any
sending app; an authority that resolves to no provider is rejected as forged, so
narrower visibility would also reject legitimate shares (see `docs/agents/security.md`).

`QUERY_ALL_PACKAGES` approval is not guaranteed. If Google Play rejects broad
visibility, scope package queries to supported apps and document that limitation.
Do not claim approval until the permission declaration has been reviewed.

## Battery optimization exemption justification

`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` lets the user open Android's system dialog to
allow Notifly to run unrestricted. The notification listener must stay alive to
capture allow-listed finance notifications as they arrive; when Android pauses the
app, payment alerts are delayed or missed. The request is made only when the user
taps "Allow background use" during setup, is optional, and the app works without it.
Google Play restricts this permission to apps whose core function is affected by
battery optimization; do not claim approval until the declaration has been reviewed.

## Privacy policy and store disclosures

Reviewed against official store guidance on 2026-10-20. The public-facing draft is
[`PRIVACY.md`](PRIVACY.md). Policy text alone does not establish store compliance.
The current implementation is Android; re-audit the eventual iOS app and its SDKs.

Google requires a public, active, non-geofenced, non-editable policy URL (not a
PDF), a Play Console link and an in-app policy link or text. Cover developer/contact,
accessed data, purposes, recipients, security, retention and deletion. Background
notification access and installed-app visibility also need appropriate prominent
in-app disclosure before consent; a policy alone is insufficient.
See [Google Play User Data](https://support.google.com/googleplay/android-developer/answer/10144311).

Complete all bracketed policy fields: the solo developer's legal name, working
privacy email, effective date, actual Sentry retention for each enabled product,
support retention, processing region and applicable transfer arrangements.
Confirm the stated audience matches the app and store target-age declarations.
Check processor terms support the policy's protections and establish a workable
privacy-request/deletion process. The policy uses Sentry's documented standard
of **30 days for logs and application metrics**, at the user's request.
This is the default across Developer, Team, Business and Enterprise plans;
crash events and traces have different, plan-dependent periods. Verify the
configured service uses these defaults and confirm backup/deletion delays before
publication. A query lookback limit is not necessarily a deletion deadline.
See [Sentry Data Retention Periods](https://docs.sentry.io/security-legal-pii/security/data-retention-periods/).
Do not promise identifiable deletion without testing it.

The in-app link points to `https://notifly.bsumatra.dev/privacy`. Publish the
completed policy there and verify it without authentication and across regions.
The research browser could not access it on 2026-10-20; that is not proof it is
offline or verification that it is live.

### Google Play Data Safety

Reconcile the form with the actual release payloads and all distributed versions:

- Crash reports: **App info and performance > Crash logs**, with **Diagnostics**
  or **Other app performance data** where applicable to the enabled traces/logs.
- Usage counts and review/capture actions: assess **App activity > App
  interactions**. Source package identifiers expose which app produced a capture;
  assess **Installed apps** as well.
- Bug-report descriptions: assess **App activity > Other user-generated content**
  and any other personal-data categories actually collected. Do not claim that
  free text cannot contain personal or financial information.
- Inspect SDK event/install identifiers and retained network metadata for
  **Device or other IDs**, location or other applicable categories. Disabling
  default PII does not prove that reports are anonymous.

Both telemetry switches default off, but optional collection still needs
declaration. Local-only ledger, notification and OCR processing is not collection
for this form. GitHub requests do not upload ledger data, but hosting receives
connection metadata; verify its use before excluding categories. Apply a
service-provider or user-initiated-sharing exemption only when its conditions
hold; name recipients in the policy regardless. Use analytics/app-functionality
purposes as applicable and verify HTTPS and deletion answers.
See [Data Safety guidance](https://support.google.com/googleplay/android-developer/answer/10787469).

### Apple App Store

For an iOS release, provide the policy URL in App Store Connect and an easily
accessible in-app link. Describe collection, uses, equivalent protection by
recipients, retention/deletion and consent withdrawal. Verify these against the
shipping app, not Android assumptions.
See [App Review Guidelines, section 5.1](https://developer.apple.com/app-store/review/guidelines/#privacy).

Complete App Privacy answers for developer and SDK collection: assess Crash
Data, Performance Data, Other Diagnostic Data, Product Interaction, Customer
Support/Other User Content and identifiers against actual payloads. Evaluate
linkage to identity/device and tracking separately; no ads does not automatically
mean no linked data. Local processing is not collection. Do not use Apple's
feedback or product-improvement disclosure exemptions unless every condition
is met. See [App Privacy Details](https://developer.apple.com/app-store/app-privacy-details/).

No genuine Notifly login account currently exists; local financial-account records
are not a cloud account. If account creation ships, add in-app account deletion
for both stores, plus Google's external deletion-request page and Console URL.
Delete associated data and explain any required retention.
See [Google account deletion](https://support.google.com/googleplay/android-developer/answer/13327111)
and [Apple account deletion](https://developer.apple.com/help/app-review/guideline-reference/5-1-1-account-deletion/).

### Implementation checks before publishing

- Resolve KI-028 by scrubbing or disabling unsafe automatic performance traces,
  then update the policy's current-limitation paragraph to match verified behavior.
  Merely disclosing possible sensitive context is not a substitute for protecting it.
- Inspect synthetic release-build Sentry payloads, including device/install IDs,
  traces, metrics, feedback and queued delivery after consent withdrawal.
  Verify processor retention/region and deletion behavior in the configured project.
- Verify notification/installed-app consent, both diagnostic switches, the bug
  form's transmission disclosure, raw-text deletion, seven-day cleanup and full
  local deletion. Confirm exports warn about their unencrypted contents.
- Recheck children/target-audience declarations; a generic age sentence cannot
  replace applicable [Google Families requirements](https://support.google.com/googleplay/android-developer/answer/9893335)
  or Apple's child-privacy rules. Obtain jurisdiction-specific review as needed.

These checks are pending; this documentation change does not claim they passed.

## Release numbering

The displayed version comes from the release tag or `VERSION`; Android update ordering
uses `versionCode`. `app/build.gradle.kts` reads `NOTIFLY_VERSION_CODE` as a positive
`Int`, with `1` as the local-build default. Local builds do not allocate release codes.

`.github/workflows/release.yml` sets that variable to the workflow's `github.run_number`
plus one. Codes follow release-run creation order, independently of worktree names,
commit counts and merge order. Rerunning a run retains its code; start a new run for a
new release. If replacing the workflow resets numbering, adjust the code allocation
above the highest distributed code before publishing.

Before publication, inspect the generated APK metadata
(`app/build/outputs/apk/release/output-metadata.json`) and the bundle's version code.
The new code must exceed the highest distributed code; check this even when runs finish
or drafts are published out of order. A version code orders installations, not schema
migrations: follow [Database worktrees](agents/workflow.md#database-worktrees) for compatibility.

## Release gates

- Publish the final privacy-policy URL and operator contact information.
- Supply signing credentials through the existing CI secrets; never commit a keystore.
- Enrol in Play App Signing so Google holds the app signing key. Keep the upload key
  offline except when CI or a release needs it.
- Verify the artifact's [release numbering](#release-numbering) before publishing.
- Install and run the minified release on a real device. Verify Room, DataStore,
  Koin initialization, CRUD, permission return, listener rebind, and app upgrades.
- Test GCash and Maya delivery, repeated updates, disabled apps, raw-text retention,
  delete/undo, airplane mode, and process restarts.
- Review all four palettes against Figma, including contrast and large text.
- Test TalkBack focus order and labels, 48dp touch targets, and the Arabic RTL preview.
- Cloud sync and confidence tiers are not shipping features until authentication,
  backend delivery, and confidence behaviour are implemented and verified. The
  offline build must not advertise successful sync.
