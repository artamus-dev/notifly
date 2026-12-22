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

Complete all bracketed policy fields: the solo developer's legal name, a
dedicated Data Protection Officer mailbox (a role address, not a personal one),
a postal address, effective date, actual Sentry retention for each enabled product,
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
It was not reachable when last checked on 2026-10-20.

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

- Inspect synthetic release-build Sentry payloads, including device/install IDs,
  traces, metrics, feedback and queued delivery after consent withdrawal. Confirm
  performance payloads stay dropped (KI-028, fixed in v0.11.0) and that the policy's
  tracing paragraph matches.
  Verify processor retention/region and deletion behavior in the configured project.
- Verify notification/installed-app consent, both diagnostic switches, the bug
  form's transmission disclosure, raw-text deletion, seven-day cleanup and full
  local deletion. Confirm exports warn about their unencrypted contents.
- Recheck children/target-audience declarations; a generic age sentence cannot
  replace applicable [Google Families requirements](https://support.google.com/googleplay/android-developer/answer/9893335)
  or Apple's child-privacy rules. Obtain jurisdiction-specific review as needed.

These checks are pending.

### Philippine Data Privacy Act

Reviewed on 2026-11-12 against RA 10173, its IRR, NPC Circulars 16-03, 2022-01,
2022-04 and 2023-04, and NPC Advisories 2017-01, 2021-01 and 2024-03. This is a
research summary, not legal advice; obtain Philippine legal review before
publication. The developer is in the Philippines, so the Act applies to what the
developer processes (IRR Section 4). Financial records are personal information
but not "sensitive personal information" under Section 3(l) of the Act.

Interpretation needing legal review: the policy treats the developer as controller
only for data that reaches them (diagnostics, bug reports, correspondence). Ledger,
notification and OCR data stays on the user's device and is the user's own
personal processing. Keep it that way: any feature that sends this data to the
developer changes the analysis.

The public policy now states the Act's notice items (IRR Section 34(a)(2)): data,
purposes, lawful basis where not consent, recipients, controller and DPO contact,
retention and each data subject right, including a complaint to the NPC. It uses
the NPC age of 18, a response time of 30 working days plus one 15-working-day
extension (Advisory 2021-01 Section 5(E)) and the 72-hour breach notice (Circular
16-03, required only when its three Section 11 conditions are met).

- [ ] **DPO contact.** Every controller needs a DPO; an individual controller is
  the de facto DPO (Advisory 2017-01). Publish title, dedicated email and postal
  address in the policy and on the website. A phone number is recommended, not
  required by a Circular.
- [ ] **Registration.** Below the Circular 2022-04 Section 5 thresholds (250
  employees, sensitive personal information of 1,000 or more people, high-risk
  processing, or automated decision-making/profiling), file the notarized Annex 1
  sworn declaration of exemption (Section 6) or register voluntarily. File a new
  declaration within 10 days of a contact change; register within 20 days if a
  threshold is crossed. Without registration, never display the NPC Seal or claim
  "NPC-registered" status.
- [ ] **Keep on-device suggestions out of profiling.** The classifier proposes
  drafts the user reviews. Profiling or automated decisions about users require
  registration in all instances (Circular 2022-04 Section 5(A)).
- [ ] **Breach procedure.** Write a one-page incident procedure naming the
  developer as decision-maker (Circular 16-03 Sections 4-5), review it yearly, and
  document every incident. Uncertain: whether the yearly Annual Security Incident
  Report through the NPC DBNMS applies to an unregistered operator (Advisory
  2026-03 says "all" controllers file, including zero-incident reports).
- [ ] **Sentry agreement.** Confirm the Sentry DPA is accepted for the project and
  requires prompt breach reports to the developer. The developer stays accountable
  for data sent abroad (Act Section 21); no adequacy decision, NPC approval or
  model clauses are required. Verify: NPC Advisory 2024-01 model clauses are
  voluntary (taken from secondary sources).
- [ ] **Just-in-time notices.** Circular 2023-04 Sections 3(B) and 9(C) make
  just-in-time and layered notices the default, carrying the controller's identity,
  DPO contact and a brief description, and withdrawal must use the same interface
  (Section 13). The diagnostics dialogs and the bug form describe the data and
  recipient, say the developer is responsible and is the DPO, and link to the
  policy for contact details. Still open: the policy's name and DPO contact are
  bracketed, so the notices are complete only once those are filled in and the
  policy is published at the linked address. Confirm in legal review that a link
  is enough. The notification-access disclosure carries no such notice because
  that data never reaches the developer.
- [ ] **Target audience.** The policy now says Notifly is for adults (under 18
  only with a parent's or guardian's permission). Set the Play Console target
  audience to 18+ to match. The NPC sets no lower digital age of consent.
  Advisory 2024-03 covers services "likely to be accessed by children", so a
  stated adult audience does not settle it: record that judgment, or a child
  privacy impact assessment (Section 2(A)), before publication.
- [x] **Retained secrets.** With raw-text retention on, text that mentions a
  one-time password, PIN or verification code is not stored
  (`NotificationIdentifiers.mentionsSecret`). Matching uses English wording, which
  the policy states.
- [ ] **Language.** Notices must be understandable to the average member of the
  target audience (Circular 2023-04 Section 3(E)). English is not prohibited;
  consider a Filipino summary if the audience needs it.
- [ ] **Watch list.** Re-check at each policy review: DPA amendment bills, the
  AI and cybersecurity bills, and any NPC privacy impact assessment circular.
  None was enacted as of 2026-11-12.

Out of scope while Notifly stays free, holds no money and uses no bank APIs:
BSP rules (Circulars 1160, 1122, 808 and 982; RA 11127), RA 11765, bank secrecy
laws, RA 12010 duties, the Internet Transactions Act (applies once anything is
sold) and the SEC/NPC lending-app rules. RA 12010 still sets a conduct boundary:
never ask for account credentials, and never send one-time passwords or other
access codes off the device. RA 10175
offenses need access "without right"; read only the sources the user allows.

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
- Before tagging, run the full checks on master and confirm that enough
  [Actions minutes](agents/workflow.md#actions-minutes) remain.
- Verify the artifact's [release numbering](#release-numbering) before publishing.
- Install and run the minified release on a real device. Verify Room, DataStore,
  Koin initialization, CRUD, permission return, listener rebind, and app upgrades.
- Test GCash and Maya delivery, repeated updates, disabled apps, raw-text retention,
  delete/undo, airplane mode, and process restarts.
- Review all four palettes against Figma, including contrast and large text.
- Test TalkBack focus order and labels, 48dp touch targets, and the Arabic RTL preview.
- Cloud sync and confidence tiers are not shipping features until authentication,
  backend delivery, and confidence behavior are implemented and verified. The
  offline build must not advertise successful sync.
