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

Non-reversible notification fingerprints are retained locally to prevent duplicate
transactions after the log is cleared. They contain no raw text and are removed
when app data is cleared or the app is uninstalled.

The current build does not authenticate to or upload to a cloud service for
transaction sync. Confirmed transaction changes are queued locally for a future
opt-in sync connection. That connection must send only reviewed transaction
fields, never notification bodies, source capture identifiers, or device-only
notes. This policy must be updated with the chosen service, storage region,
retention, and account-deletion procedure before cloud sync is enabled.

Notifly includes an opt-in crash reporter (Sentry), off by default. It does not
initialize until you turn on "Send crash reports" in Settings, and stops
transmitting immediately if you turn it back off. Builds without a Sentry
project configured show the setting as "Not available in this build" and never
send reports. When enabled, a crash or
error report sent to Sentry contains: the exception type, a stack trace, device
model, and OS/app version. It never contains: notification bodies, exception
messages (stripped before sending, since a message can quote parsed
notification text), screenshots, view hierarchies, or transaction data.
Performance tracing is disabled, and performance transaction payloads are dropped.
Structured logs and transaction metrics are enabled only while the setting is on. Logs accept only the fixed message "Error reported".
Metrics count parsed, reviewed, kept, discarded, confirmed, and capture-to-manual conversions. They include only a fixed reason category,
transaction direction,
and source app package; automatic user, device, amount, merchant, account, and
notification attributes are removed before sending. Session replay remains
disabled. Two accepted limitations of this model: a crash in the first moments of
app startup, before your
preference loads, is not captured; and a report already queued on the device
before you turn reporting off may still be delivered once you turn it back on.

There are no advertising SDKs. Android backup is disabled. You can save a
backup file yourself from Settings > Your data; it holds your accounts,
transactions, bills, debts and settings, but no notification text and no app
PIN. New backups use authenticated AES-256-GCM encryption and a separate password
of at least 12 characters; keep this password separately because it cannot be recovered.
The file goes only where you choose to save it. Older unencrypted ZIPs require an
explicit legacy-restore choice. CSV exports remain readable files and are labeled as such.
Exports and restore require a fresh app PIN check when a PIN is configured.

On Android, SQLCipher encrypts the local database, and Keystore-backed AES-GCM encrypts
app preferences and saved budget-widget configuration. Existing local files are migrated;
missing keys or authentication failures do not reset the app lock or silently erase the ledger.
Storage encryption does not require app unlock, so notification capture continues in the
background. It protects stored files, not data already available to a compromised running app.
Uninstalling or clearing app data removes access to the device-bound keys; use an encrypted
backup and its separate password to recover on another installation.

Screenshots and non-secure screen sharing are blocked for app windows. Private widgets show
only a generic prompt when the PIN or hidden amounts are enabled. These protections cannot
prevent someone photographing the screen or every action by a privileged accessibility service.
Uninstalling the app removes its local data. You can revoke notification access in Android
Settings and disable individual apps in Notifly's allow-list at any time.
