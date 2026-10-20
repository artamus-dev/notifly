# Notifly privacy policy

Draft for the current offline Android build. Before publishing, the operator must
add a contact address and effective date and publish this document at a public URL.

Notifly tracks financial transactions locally. Notification access is optional;
manual entry works without it. You choose which installed apps Notifly may read.
The installed-app list is used on your device for this selection and is not uploaded.
For other apps, Notifly records only the app identifier, time, ignored result,
reason, and non-reversible fingerprint;
it does not read their notification text.

Payment notifications are parsed on your device. Parsed transactions always need
your review before they affect the balance. Raw notification text is never sent
to a server or written to diagnostic logs. Raw text retention is off by default.
If enabled, text is stored locally for troubleshooting. Turning retention off
erases stored bodies. Expired captures are removed during maintenance and when
capture or log viewing resumes; operating-system scheduling may delay maintenance.
You can clear the notification log separately from your transactions.

You can also share one screenshot or receipt image to Notifly. Its text is read on
your device with the Tesseract recognizer; the image is held in memory
only, is never saved by Notifly, and neither it nor the recognised text is sent
anywhere. The recognised text follows the same raw-text rules as notifications.
The optional accurate model is downloaded from GitHub only when you turn it on;
the request carries no data from the app.

Notifly also fetches a list of known banking and shopping apps from GitHub, at most once a day, to
suggest which of your installed apps to listen to. The request carries no data from the app, and the
matching against your installed apps happens on your device.

Non-reversible notification fingerprints are retained locally to prevent duplicate
transactions after the log is cleared. They contain no raw text and are removed
when app data is cleared or the app is uninstalled.

The current build does not authenticate to or upload to a cloud service for
transaction sync. Confirmed transaction changes are queued locally for a future
opt-in sync connection. That connection must send only reviewed transaction
fields, never notification bodies, source capture identifiers, or device-only
notes. This policy must be updated with the chosen service, storage region,
retention, and account-deletion procedure before cloud sync is enabled.

Notifly offers two independent Sentry settings, both off by default:

- "Send crash reports" sends exception types, stack traces, device model and
  OS/app versions. Exception messages and breadcrumbs are stripped before sending
  because they can contain private text.
- "Send usage statistics" sends performance traces, fixed diagnostic logs (only
  "Error reported"), error counts and counts of captures parsed, reviewed, kept,
  discarded, confirmed or converted to manual entries. Count attributes include
  only a fixed reason category, transaction direction and source app package
  identifier. Automatic user, device, amount, merchant, account and notification
  attributes are removed from metrics before sending.

Neither setting sends notification bodies, shared images, screenshots, view
hierarchies or transaction details such as amounts, merchants or accounts.
Session replay is disabled. Sentry initializes only after at least one setting
is enabled. New events require their corresponding setting; turning both off
closes Sentry. Builds without a Sentry project configured show
both settings as "Not available in this build" and never send reports or metrics.
Usage consent stays on the device and is not included in exported backups.

Two accepted limitations: crashes before the preference loads are not captured;
data already queued before disabling a setting may still be delivered after it is
disabled, including while the other Sentry setting remains enabled. Turning both
settings off closes Sentry but may not cancel envelopes already queued for delivery.
The public policy is at https://notifly.bsumatra.dev/privacy.

There are no advertising SDKs. Android backup is disabled. You can save a
backup file yourself from Settings > Your data; it holds your accounts,
transactions, bills, debts and settings, but no notification text and no app
PIN. The file is not encrypted and goes only where you choose to save it.
Uninstalling the app removes its local data. You can revoke notification access in Android
Settings and disable individual apps in Notifly's allow-list at any time.
