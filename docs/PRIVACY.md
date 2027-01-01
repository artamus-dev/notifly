# Notifly Privacy Policy

**Effective date:** [DATE OF PUBLICATION]

**Last updated:** 30 December 2026

**Personal information controller:** [DEVELOPER'S LEGAL NAME], an independent app
developer in the Philippines

**Data Protection Officer:** the developer acts as Notifly's Data Protection
Officer. Email: [DEDICATED DPO EMAIL ADDRESS]. Postal address: [POSTAL ADDRESS].

> Publication draft: complete the bracketed fields and the release checks in
> [Store submission notes](PLAY_STORE.md) before publishing. This policy describes
> the current Android implementation. It is not a statement of store approval.
> Remove this draft notice only after those checks are complete.

## 1. About this policy

Notifly is a personal finance tracker operated by the developer identified above
("I", "me", or "the developer"). This policy is Notifly's privacy notice. It
explains how Notifly handles your information and how you can control it. The
developer is based in the Philippines, so the Data Privacy Act of 2012
(Republic Act No. 10173), its Implementing Rules and Regulations and the issuances
of the National Privacy Commission (NPC) apply to the personal information the
developer processes.

Most of what Notifly handles never reaches the developer. Your ledger, captured
notifications and shared images are processed and stored on your phone. The
developer receives only what is described in sections 5 and 6: optional
diagnostics, bug reports you send, and messages you send directly.

Notifly is not a bank, e-money issuer, lender or payment service. It does not hold
or move money, does not connect to bank or e-wallet systems, and never asks for
your bank or e-wallet username, password, PIN or one-time password. It is not
affiliated with the banks and wallets whose notifications it reads.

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
payment references and account identifiers where present; tags; links between a
purchase and its refunds, split lines or shared costs; expected income; budgets;
bills; card statement details; saved statement comparisons; debts and repayments; savings goals, their set-asides and optional cover photos;
daily, weekly and monthly missions and the notes you write; pay schedules; the apps you allow and the categories you assign them; merchant rules; notification templates;
sender names you block; saved CSV column layouts; and app
preferences, recent searches and the saved views you name.

These records are used on your device to maintain your ledger, calculate
balances, display spending insights, manage budgets and debts, and provide
reminders and widgets. Capture and import generally create items requiring your
review before they affect the headline balance; transfers between your own
accounts are an exception.

The app may keep a local queue of confirmed transaction changes, including
deletion records. Only if you pair with a self-hosted server (Settings >
Self-hosted server), Notifly sends confirmed peso (PHP) transaction titles, amounts,
currency, type, category, date and transfer fee to the server you enter. If the
server accepts them, it also sends the names you gave the accounts each transaction
uses, including for transactions you synced earlier and after you rename an account.
That server is your own: its owner receives the data, not the app developer. Account
ids, last four digits, account balances, notes, tags, merchant rules, notification
templates, notification text, capture ids, images, drafts, unconfirmed transactions
and transactions in other currencies are not sent. When you first pair, all your confirmed peso
transactions are queued for upload.

If the server supports two-way sync and its owner approves this device, Notifly
also downloads the same fields for transactions recorded on your other devices or
on the server. Before the first upload it shows you what would be sent and waits
for your approval. Downloaded transactions, changes and deletions are stored on
this device and listed for review; they do not change your ledger until you
accept them. Ignoring one affects only this device.

If you restore a backup that this phone made while paired with the same server,
Notifly keeps the pairing and queues the restored confirmed peso transactions
again where the server may not have them. With two-way sync it compares both
ledgers and asks you before uploading. If you restore any other backup while paired, uploads stay paused.

While the server address field is open, Notifly looks for Notifly servers that
announce themselves on your local network. It sends only a standard discovery
query, with none of your data, and does not store the results, except the address
of a server you pair with.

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

Notifly does not extract reference numbers from notifications that mention a
one-time password, PIN or verification code, and does not treat an amount next
to a one-time password or verification code as a payment. Like all notification
text, these notifications are never sent off your device. Even if you turn on
raw-text retention (below), Notifly does not keep the text of a notification or
shared image that it recognizes as mentioning a one-time password, PIN or
verification code. It recognizes them by common English wording, so an unusual or
non-English message could still be kept until its log entry expires: 30 days unless
you choose another time, up to 90 days (see section 8). The log still records that
the notification arrived, without its text.

For messaging apps, you can block senders by name. If you block any sender for an
app, Notifly compares the sender names in that app's notifications with your list
on your device, before reading the message text, and ignores a notification that
matches. The names you block are stored until you remove them.

You can write notification templates that tell Notifly how to read an app's
alerts. A template stores the wording you type, the app, the direction and an
optional merchant name. Notifly does not copy a captured notification into a
template, and the example you use to test one is not saved. Templates stay on
this device until you delete them and are not included in backups. Merchant rules
store merchant names with the category or account to suggest. Notifly can learn a
rule from your category choices, and you can edit or delete rules.

Notifly reads amounts with on-device rules and uses an on-device text
classifier to suggest whether a notification is income, an expense or neither.
Captured income and expenses are drafts for you to review; transfers between your
own accounts are the exception described in section 2. These suggestions are not
used to make decisions about you, to profile you, or to evaluate you, and they
are not sent to the developer.
Notification text may name other people, such as the sender of a transfer; that
text stays on your device under the same rules.

The capture feature does not upload raw notification bodies or write them to
diagnostic logs. Keeping raw text is off by default. If you turn it on, raw text
is stored locally for troubleshooting. Turning it off erases retained bodies.
The notification log can be cleared separately from your transactions.

## 4. Shared images, file imports and downloads

When you explicitly share a receipt or screenshot with Notifly, Tesseract reads
its text on your device. Notifly holds the image in memory for processing, and
keeps a loan statement in memory while you review it so you can compare amounts.
It does not save or upload the image. The original image remains wherever you stored it.
Recognized text follows the raw-text retention rules; extracted financial fields
may become ledger records.

The standard recognition model is bundled with the app. If you enable the
optional accurate model, Notifly downloads it from GitHub. Disabling that option
deletes the downloaded model. No receipt image, recognized text or ledger data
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

CSV, backup and monthly report PDF files you choose to import are processed on your device.
Notifly does not upload their contents to an import service. A report PDF is read in memory and
never saved or logged; Notifly keeps only the transactions you then import.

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

The basis for crash reports, usage statistics and bug reports is your consent,
given by turning on the setting or sending the form. Crash reports and usage
statistics are separate choices, and bug reports need crash reports turned on.
None of them is required to use Notifly. You withdraw consent by turning the
same switch off in **Settings > Privacy & security**. Withdrawing stops new data of that
type; it does not delete reports Sentry already received. To have those deleted,
contact the Data Protection Officer.

Sentry processes diagnostic data for the developer under the applicable service
agreement. See [Sentry's data processing terms](https://sentry.io/legal/dpa/).
Its general [Privacy Policy](https://sentry.io/privacy/) separately describes
Sentry's own privacy practices.

## 6. Exports, backups and information you choose to share

You can export transaction CSV files, save a monthly report PDF, or use **Settings > Your data > Back up
all data**. Backup files contain financial records, savings goals and their cover
photos, missions and notes, tags, merchant rules, blocked sender names, saved statement comparisons, supported preferences and capture metadata, including app identifiers and duplicate-detection fingerprints.
They exclude raw notification bodies, notification templates and the app PIN. Usage-statistics consent
is not backed up; the crash-report preference is included.

New backup files use authenticated AES-256-GCM encryption with a separate
password of at least 12 characters. Keep this password separately; it cannot be
recovered. Notifly keeps the time of your last verified backup on the device to
show its age and, if you turn on backup reminders, to remind you after 30 days.
That time is not included in backup files and is not sent anywhere.

Weekly backups are **off** by default. If you turn them on, Notifly saves an
encrypted backup to a folder you choose about once a week and keeps the newest
three. To do that without you, it stores your backup password on the device,
encrypted with a device-bound key. The password, the folder and the backup
history are not included in backup files and are not sent to the developer.
Turning weekly backups off erases the stored password; files already saved stay
in the folder until you delete them. If a cloud or other storage app provides
the folder, that provider receives the encrypted files.

Older unencrypted backups require an explicit legacy-restore choice.
**CSV exports and report PDFs are not encrypted** and are labeled as readable files. CSV exports list each transaction with its notes, tags, account names and source app. Report PDFs list amounts, titles, categories and account names for one month, and never notes, tags, notification text or images. Exports and
restores require a fresh app PIN check when a PIN is set. Files are saved to the
location you choose. If you select cloud storage or share a file with another app or
person, that recipient receives it under its own privacy practices. Android's
automatic app backup and device-transfer backup are disabled.

If you contact the developer, your message, email address and any information
you choose to provide are used to respond to your request. The basis is that you
asked for a reply, and the developer's legitimate interest in supporting the app
and keeping a record of privacy requests. Avoid sending sensitive financial
records. Public issue trackers are public; do not post
private records there.

## 7. Recipients and purposes

The developer receives only information transmitted through the optional
reporting features or communications you initiate, not remote access to your
local ledger. Sentry provides diagnostics processing; GitHub delivers the app
catalog and optional recognition model. GitHub sees connection information for
these requests; the developer relies on its legitimate interest in keeping the
app catalog current, and on your request when you download the accurate model.
If you pair a self-hosted server, its owner receives the confirmed transaction
fields described in section 2. Your selected file destinations and communication
providers process information you send through them.

Notifly has no advertising SDKs. The developer does not sell personal data or
use it for targeted advertising or tracking you across other companies' apps
and websites.

Information held by the developer may be disclosed when legally required,
to respond to a valid legal request, or to protect legal rights or security,
limited to what is necessary. This does not give the developer access to
information that exists only on your device.

## 8. Retention and deletion

- **Local financial records and settings:** remain until you remove them or
  clear the app's storage. This includes tags, merchant rules, notification
  templates and blocked sender names. Deleting a transaction removes its ledger row, but
  related capture logs, duplicate-detection fingerprints or local deletion
  records may remain separately.
- **Capture logs and retained raw text:** are kept for 30 days unless you
  choose 7, 14, 60 or 90 days on the Notification log screen.
  Expired entries are removed during maintenance and when capture or log viewing
  resumes; Android scheduling or an inactive app can delay removal. You can
  clear the log sooner. Disabling raw-text retention erases stored bodies. Text
  recognized as mentioning a one-time password, PIN or verification code is not stored.
- **Duplicate-detection fingerprints:** contain no raw text and remain after
  clearing the log or deleting a transaction to prevent duplicate captures.
  Clear app storage or uninstall to remove the app's copies.
- **Sentry diagnostic logs and application metrics:** retained for 30 days under
  [Sentry's standard retention periods](https://docs.sentry.io/security-legal-pii/security/data-retention-periods/).
  This applies to optional remote diagnostics, separately from the
  on-device capture log, which is kept for 30 days by default.
- **Sentry crash events, performance traces and feedback:** retained for
  [CONFIRMED RETENTION PERIODS FOR CRASH EVENTS, TRACES AND FEEDBACK].
  Any additional provider backup/deletion delay is [CONFIRMED DELETION DELAY].
  Contact the Data Protection Officer to request deletion of identifiable diagnostic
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

Under the Data Privacy Act you have the right to:

- **Be informed** whether and how your personal information is processed. This
  policy is that information.
- **Object** to processing, and withdraw consent you gave.
- **Access** the personal information held about you, its sources, recipients
  and how it was processed.
- **Correct** inaccurate information.
- **Erase or block** information that is incomplete, outdated, false, unlawfully
  obtained, used for unauthorized purposes or no longer needed.
- **Data portability:** receive your information in a commonly used electronic
  format.
- **Damages** for harm caused by inaccurate, false, unlawfully obtained or
  unauthorized use of your information.
- **Lodge a complaint** with the National Privacy Commission
  ([privacy.gov.ph](https://privacy.gov.ph/)).

Your lawful heirs and assigns may exercise these rights after your death or
incapacity. Withdrawing consent does not affect processing already lawfully
performed.

For information on your phone, you exercise these rights yourself in the app:
view and edit records, export a CSV or backup, delete records, clear the
notification log, or clear the app's storage. The developer cannot see or change
that information. For information the developer holds (diagnostics, bug reports
and correspondence), send requests to the Data Protection Officer. There is no
fee.

Include only information reasonably needed to locate the relevant correspondence
or report, such as its approximate date. The developer may need to verify your
request and may be unable to link a diagnostic record to you. Do not send your
PIN, bank password or full ledger for verification. The developer will respond
within 30 working days of receiving your request. A complex request may take up
to 15 more working days; you will be told why.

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

If a breach affects personal information the developer holds and the law requires
notice, the developer will notify the National Privacy Commission and affected
users within 72 hours of learning of it, as NPC Circular No. 16-03 requires.

Catalog/model downloads, configured Sentry transmissions and the self-hosted
server connection use HTTPS. The app never uses plain HTTP for your server.
Remote providers may process information outside your country.
The developer's Sentry service region is [CONFIRMED REGION]; applicable
international-transfer safeguards are [CONFIRMED ARRANGEMENTS, WHERE REQUIRED].
Under the Data Privacy Act the developer remains responsible for personal
information sent to Sentry or another provider for processing, in the
Philippines or abroad. Provider arrangements must protect data consistently
with this policy and applicable law.

## 11. Children

Notifly is a personal-finance tool intended for adults. Under Philippine law, a
child is anyone under 18. Users under 18 should use Notifly only with a parent's
or guardian's permission, and only a parent or guardian should turn on crash
reports, usage statistics or bug reports for them. The developer does not
knowingly collect children's personal information. If you believe a child has
sent personal information, contact the Data Protection Officer so the developer
can investigate and delete information under their control.

## 12. Changes and contact

Updates will appear at the
[Notifly privacy-policy address](https://notifly.bsumatra.dev/privacy)
with a revised date. Material changes, such as a new purpose, recipient or
controller, will be brought to your attention in the app or through another
appropriate notice before they apply, with the chance to object or withdraw
consent. New optional data uses requiring consent will not begin merely because
this policy changes.

For privacy questions or requests, contact the Data Protection Officer,
**[DEVELOPER'S LEGAL NAME]**, at **[DEDICATED DPO EMAIL ADDRESS]** or
[POSTAL ADDRESS].
