# Play Store submission notes

## Notification access disclosure

Notifly uses notification access to identify payments from financial apps explicitly
selected by the user. It extracts the amount, merchant, and payment direction on the
device. Every result requires review; raw text is never uploaded. Permission can
be declined or revoked without losing manual-entry functionality.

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

## Data Safety section

Declare *Crash logs* and *Diagnostics* under App activity: collected, not shared
with third parties beyond the processor (Sentry), user can request deletion,
encrypted in transit. Mark both optional — the crash reporter is opt-in and off
by default, and Google requires this declaration regardless of opt-in status.
Do not declare Personal info, Financial info, or Messages as collected: those
never leave the device (see `PRIVACY.md`).

Shared-image import uses Tesseract text recognition (bundled model). Images and
recognised text stay on the device and no SDK reports usage. The optional accurate
model is downloaded from GitHub only when the user turns it on; the request sends
no user data, so it adds nothing to the data-safety declaration.

## Release gates

- Publish the final privacy-policy URL and operator contact information.
- Supply signing credentials through the existing CI secrets; never commit a keystore.
- Enrol in Play App Signing so Google holds the app signing key. Keep the upload key
  offline except when CI or a release needs it.
- Install and run the minified release on a real device. Verify Room, DataStore,
  Koin initialization, CRUD, permission return, listener rebind, and app upgrades.
- Test GCash and Maya delivery, repeated updates, disabled apps, raw-text retention,
  delete/undo, airplane mode, and process restarts.
- Review all four palettes against Figma, including contrast and large text.
- Test TalkBack focus order and labels, 48dp touch targets, and the Arabic RTL preview.
- Cloud sync and confidence tiers are not shipping features until authentication,
  backend delivery, and confidence behaviour are implemented and verified. The
  offline build must not advertise successful sync.
