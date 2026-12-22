# Scheduled backups keep the backup password, wrapped by a device key

A scheduled backup runs with nobody there to type a password, so something that can encrypt the file has to stay on the device. When a person turns scheduled backups on, Notifly stores their backup password encrypted with the device-bound Android Keystore key that already protects its other private files. It is off by default. The key only protects the stored copy: the backup file is encrypted from the password exactly as a manual one is, so any installation can restore it with the password alone.

## Considered options

- **Keep only keys derived from the password.** The file format also keys its inner database with a plain SHA-256 of the password, so that hash would have to be stored too, and a weak password can be guessed from it quickly. This hides little for extra code.
- **A random key per backup, wrapped by the password.** This needs a new file format that older versions cannot restore.
- **Overwrite one file.** This would work with providers that offer single files but not folders, such as Google Drive. A write that stops halfway would destroy the only backup.

Anything able to use the Keystore key as Notifly can already read the live ledger. The added exposure is the password itself, and older files that share it, so setup asks for a password used nowhere else.

## Consequences

- Each run writes a new file to the chosen folder, reads it back and authenticates it, and only then deletes older ones. The three newest are kept. Notifly deletes only scheduled files this installation recorded creating, never manual backups, another phone's files, or files left in a previously chosen folder.
- Setup counts only once the first backup verifies. A failed change leaves the previous setup working.
- Android decides when a run happens. Notifly checks daily while the battery is not low and backs up when a week has passed since the last scheduled backup, or when the last run failed. Manual backups do not move the schedule.
- A failed run, a run cut short, and a week that Android skipped all show in Settings, with one notification for each stretch of failures. None of them changes the age of the last backup.
- The app PIN has no part in this. Changing or removing it changes nothing. Turning scheduled backups on, or changing the folder or password, asks for the PIN when one is set.
- If the folder is gone or its access is revoked, the schedule stays on and asks for a folder. If the stored password cannot be read, it asks for setup again. Neither falls back to an unencrypted or differently keyed file.
- Turning it off erases the stored password and gives up access to the folder. Saved files stay.
- The password, folder and run history are never in a backup file. A new phone starts with scheduled backups off, and restoring on the same phone keeps its setup.
