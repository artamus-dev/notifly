# Notifly Privacy Policy

**Effective date:** [DATE OF PUBLICATION]

**Last updated:** 20 October 2026

**Operator:** [DEVELOPER'S LEGAL NAME], an independent app developer

**Privacy contact:** [PRIVACY EMAIL ADDRESS]

> Publication draft: complete the bracketed fields and the release checks in
> [Store submission notes](PLAY_STORE.md) before publishing. This policy describes
> the current Android implementation. It is not a statement of store approval.
> Remove this draft notice only after those checks are complete.

## 1. About this policy

Notifly is a personal finance tracker operated by the developer identified above
("I", "me", or "the developer"). This policy explains how Notifly handles your
information and how you can control it.

Notifly stores your financial records on your device. You do not need to create
a Notifly login account or provide bank login credentials. Financial "accounts"
within the app are records you manage, not accounts with an online Notifly service.
The current build has no hosted cloud account or sync service. If you pair with your
own self-hosted Notifly server, the app sends only confirmed transaction fields to
that server as described below.

Notification capture is an Android feature. iOS does not allow Notifly to read
other apps' notifications. There is currently no released iOS app; any future
iOS release will require an updated policy describing its actual features and
data handling.

## 2. Financial records and preferences

Notifly processes the information you enter, import, or choose to capture:
accounts and balances; transaction amounts, dates, merchants, categories, notes,
payment references and account identifiers where present; budgets; bills;
debts and repayments; savings goals, their set-asides and optional cover photos;
daily, weekly and monthly missions and the notes you write; pay schedules; the apps you allow and the categories you assign them; and app
preferences and recent searches.

These records are used on your device to maintain your ledger, calculate
balances, display spending insights, manage budgets and debts, and provide
reminders and widgets. Capture and import generally create items requiring your
review before they affect the headline balance; transfers between your own
accounts are an exception.

The app may keep a local queue of confirmed transaction changes, including
deletion records. Only if you pair with a self-hosted server (Settings >
Self-hosted server), Notifly sends confirmed transaction titles, amounts,
currency, type, category, date and transfer fee to the server you enter. That
server is your own: its owner receives the data, not the app developer. Account
ids, notes, notification text, capture ids, images, drafts and unconfirmed
transactions are not sent. When you first pair, all your confirmed transactions
are queued for upload.

The connection uses HTTPS only. Before you pair, Notifly contacts the server
without sending any secret and shows its certificate fingerprint for you to
compare with the one on the server. After you confirm, Notifly accepts only that
certificate, so the data is encrypted in transit and cannot be read or
redirected by others on the network. If the server's certificate changes, sync
stops and you must pair again. The server stores accepted records encrypted at
rest, but its owner holds the key and can read them: sync is not end-to-end
encrypted. The owner controls access, backups and deletion; revoking a device
stops future access but keeps records already received. Disconnecting in the app
removes the stored credential from your phone but does not remove the server
registration or the records already on the server; ask the server's owner to
delete them. The local queue retries after network or approval failures and
keeps changes until the server acknowledges them.

The device token, certificate pin, server address and server identity are
encrypted with Android Keystore-backed AES-GCM in app-private storage and
excluded from Android backup. Pairing codes are used only to pair and are not
retained. The self-hosted server receives your network address, device details,
sync requests and confirmed transaction fields. Notifly does not send this sync
data to the app developer.

## 3. Android notification access and installed apps

Notification access is optional and may operate in the background after you
enable it. Notifly explains this access before directing you to Android's
permission settings. You choose which apps may supply payment notifications.
Manual entry remains available if you decline or revoke access.

Notifly reads installed-app names, icons and package identifiers on your device
to display the app picker, show app icons beside accounts and transactions, and
suggest supported finance apps and categories for apps it knows. The installed-app
inventory is not uploaded. If you separately enable usage statistics, the source
app identifier associated with a capture may be sent as described in section 5.

For apps you allow, Notifly processes notification text on your device to
identify transaction details. For other apps, it does not read notification
text and stores nothing about the notification.

The capture feature does not upload raw notification bodies or write them to
diagnostic logs. Keeping raw text is off by default. If you turn it on, raw text
is stored locally for troubleshooting. Turning it off erases retained bodies.
The notification log can be cleared separately from your transactions.

## 4. Shared images, file imports and downloads

When you explicitly share a receipt or screenshot with Notifly, Tesseract reads
its text on your device. Notifly holds the image in memory for processing and
does not save or upload it. The original image remains wherever you stored it.
Recognised text follows the raw-text retention rules; extracted financial fields
may become ledger records.

The standard recognition model is bundled with the app. If you enable the
optional accurate model, Notifly downloads it from GitHub. Disabling that option
deletes the downloaded model. No receipt image, recognised text or ledger data
is included in the download request.

Notifly also requests an updated catalog of supported apps from GitHub at most
once a day. Matching the catalog to installed apps happens locally. These
requests do not upload your installed-app inventory or financial records.
GitHub and its delivery infrastructure receive ordinary connection information,
such as your IP address, requested resource and request time. See the
[GitHub Privacy Statement](https://docs.github.com/en/site-policy/privacy-policies/github-general-privacy-statement).

If you choose a cover photo for a savings goal, Notifly re-encodes the picked
image on your device as a smaller JPEG, which removes location and other
metadata, and stores it in the app's local database. It is not uploaded. The
original photo remains wherever you stored it, and deleting the goal or the
photo removes Notifly's copy.

CSV and backup files you choose to import are processed on your device.
Notifly does not upload their contents to an import service.

## 5. Optional diagnostics and bug reports

Notifly uses Sentry to help the developer investigate errors and improve
reliability. Two independent settings are off by default:

- **Send crash reports:** sends exception types, stack traces, an error-location
  category, device and operating-system information, and app version information.
  Exception messages, event messages and breadcrumbs are removed before sending.
- **Send usage statistics:** sends a fixed diagnostic log
  message ("Error reported"), error counts and counts of capture/review actions.
  Custom count attributes are limited to a reason category, transaction direction
  and source app package identifier. These custom counts exclude amounts,
  merchants, account details and notification text.

Performance tracing is disabled, and performance trace payloads are dropped
before sending.

Sentry's diagnostic records include technical event or trace identifiers and
SDK context. Receiving servers also see connection information such as your IP
address. These reports should not be assumed to be anonymous. Screenshots,
view-hierarchy attachments and session replay are disabled.

Sentry starts only after at least one setting is enabled. Each setting controls
new data of its corresponding type. Turning both off closes the SDK. Data
already queued may still be delivered after a setting is disabled or when
reporting is enabled again; withdrawing consent does not delete previously
received reports. Crashes before preferences load may not be reported.
Builds without Sentry configured show these settings as unavailable.

If you choose **Report a bug**, your typed description is sent to Sentry as
feedback linked to a diagnostic event. This requires crash-report consent.
The form does not attach your ledger or images, but anything you type is
transmitted: do not include bank credentials, payment details or private
notification text.

Sentry processes diagnostic data for the developer under the applicable service
agreement. See [Sentry's data processing terms](https://sentry.io/legal/dpa/).
Its general [Privacy Policy](https://sentry.io/privacy/) separately describes
Sentry's own privacy practices.

## 6. Exports, backups and information you choose to share

You can export transaction CSV files or use **Settings > Your data > Back up
all data**. Backup files contain financial records, savings goals and their cover
photos, missions and notes, supported preferences and capture metadata, including app identifiers and duplicate-detection fingerprints.
They exclude raw notification bodies and the app PIN. Usage-statistics consent
is not backed up; the crash-report preference is included.

New backup files use authenticated AES-256-GCM encryption with a separate
password of at least 12 characters. Keep this password separately; it cannot be
recovered. Older unencrypted backups require an explicit legacy-restore choice.
**CSV exports are not encrypted** and are labelled as readable files. Exports and
restores require a fresh app PIN check when a PIN is set. Files are saved to the
location you choose. If you select cloud storage or share a file with another app or
person, that recipient receives it under its own privacy practices. Android's
automatic app backup and device-transfer backup are disabled.

If you contact the developer, your message, email address and any information
you choose to provide are used to respond to your request. Avoid sending
sensitive financial records. Public issue trackers are public; do not post
private records there.

## 7. Recipients and purposes

The developer receives only information transmitted through the optional
reporting features or communications you initiate, not remote access to your
local ledger. Sentry provides diagnostics processing; GitHub delivers the app
catalog and optional recognition model. Your selected file destinations and
communication providers process information you send through them.

Notifly has no advertising SDKs. The developer does not sell personal data or
use it for targeted advertising or tracking you across other companies' apps
and websites.

Information held by the developer may be disclosed when legally required,
to respond to a valid legal request, or to protect legal rights or security,
limited to what is necessary. This does not give the developer access to
information that exists only on your device.

## 8. Retention and deletion

- **Local financial records and settings:** remain until you remove them or
  clear the app's storage. Deleting a transaction removes its ledger row, but
  related capture logs, duplicate-detection fingerprints or local deletion
  records may remain separately.
- **Capture logs and retained raw text:** have a seven-day retention window.
  Expired entries are removed during maintenance and when capture or log viewing
  resumes; Android scheduling or an inactive app can delay removal. You can
  clear the log sooner. Disabling raw-text retention erases stored bodies.
- **Duplicate-detection fingerprints:** contain no raw text and remain after
  clearing the log or deleting a transaction to prevent duplicate captures.
  Clear app storage or uninstall to remove the app's copies.
- **Sentry diagnostic logs and application metrics:** retained for 30 days under
  [Sentry's standard retention periods](https://docs.sentry.io/security-legal-pii/security/data-retention-periods/).
  This applies to optional remote diagnostics, separately from the seven-day
  on-device capture log.
- **Sentry crash events, performance traces and feedback:** retained for
  [CONFIRMED RETENTION PERIODS FOR CRASH EVENTS, TRACES AND FEEDBACK].
  Any additional provider backup/deletion delay is [CONFIRMED DELETION DELAY].
  Contact the privacy address to request deletion of identifiable diagnostic
  records or feedback before expiry.
- **Direct support and privacy correspondence:** retained for [SUPPORT RETENTION
  PERIOD OR SPECIFIC DELETION CRITERIA], unless a legal obligation requires
  longer retention. Any applicable exception will be explained when relevant.
- **Exported files and original images:** remain in their chosen locations until
  you delete them. Clearing Notifly does not delete these copies or information
  already received by Sentry, the developer or another recipient.

To remove all app-local information, use Android **Settings > Apps > Notifly >
Storage > Clear storage** (wording varies by device), or uninstall Notifly.
This removes your local ledger and preferences; restoring a saved backup can
bring backed-up information back. Delete unwanted backups separately.
The developer cannot remotely erase records held only on your phone.

## 9. Your choices and privacy rights

You can revoke notification access in Android Settings, remove individual apps
from Notifly's allowed list, disable raw-text retention, clear the notification
log, edit or delete ledger records, export records, and switch off each
diagnostic setting. You can also control reminders through Notifly and Android
notification settings. Declining optional diagnostics does not prevent use of
the local finance features.

Depending on applicable law, you may have rights to access, correct, delete or
receive a copy of personal information, restrict or object to processing,
withdraw consent, and complain to your local data protection authority.
Withdrawing consent does not affect processing already lawfully performed.

Send requests to the privacy contact above. Include only information reasonably
needed to locate the relevant correspondence or report, such as its approximate
date. The developer may need to verify your request and may be unable to link
a diagnostic record to you. Do not send your PIN, bank password or full ledger
for verification. Requests will be handled within applicable legal deadlines.

## 10. Security and international processing

Notifly uses app-private storage and offers an optional PIN and platform
biometric unlock. The PIN is stored as a salted hash, not readable text.
Biometric checks are handled by Android; Notifly does not receive or store your
fingerprint or facial template. On Android, SQLCipher encrypts the local database, and Keystore-backed AES-GCM
encrypts app preferences, saved budget-widget settings and the self-hosted
server connection (token, certificate pin and address). Storage encryption
does not require app unlock, so notification capture continues in the
background. It protects stored files, not data already available to a
compromised running app. Uninstalling or clearing app data removes access to
the device-bound keys; use an encrypted backup and its password to recover on
another installation.

Screenshots and non-secure screen sharing are blocked for app windows. Private
widgets show only a generic prompt when the PIN or hidden amounts are enabled.
These protections cannot prevent someone photographing the screen or every
action by a privileged accessibility service. Protect your device and CSV exports.
No storage or transmission method can guarantee absolute security.

Catalog/model downloads, configured Sentry transmissions and the self-hosted
server connection use HTTPS. The app never uses plain HTTP for your server.
Remote providers may process information outside your country.
The developer's Sentry service region is [CONFIRMED REGION]; applicable
international-transfer safeguards are [CONFIRMED ARRANGEMENTS, WHERE REQUIRED].
Provider arrangements must protect data consistently with this policy and
applicable law.

## 11. Children

Notifly is a general personal-finance tool and is not directed to children
under 13. The developer does not knowingly solicit their personal information
through reporting or support. If you believe a child has submitted personal
information, contact the privacy address so the developer can investigate
and delete information under their control as required by law.

## 12. Changes and contact

Updates will appear at the
[Notifly privacy-policy address](https://notifly.bsumatra.dev/privacy)
with a revised date. Material changes will be brought to your attention in the
app or through another appropriate notice. New optional data uses requiring
consent will not begin merely because this policy changes.

For privacy questions or requests, contact **[DEVELOPER'S LEGAL NAME]** at
**[PRIVACY EMAIL ADDRESS]**.
