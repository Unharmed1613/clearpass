# Encrypted backups, and with them the internet permission

clearpass can keep backups of the vault file by itself: at Koofr, Google Drive and Dropbox, and through Android's own backup. For the first it needs the internet permission. This replaces the promise of ADR 0002. The owner decided so on 24 December 2026, because a password manager whose only file is lost is worse than one that can reach the internet, and a backup made by hand is the one that is missing. Syncing still works through the file and the cloud provider's own app, as ADR 0002 describes.

## Rules

- **Only the encrypted vault file leaves the device.** The code that uploads gets bytes from the disk. It never has the master password, a key or an open vault, and works while the vault is locked.
- **One way out.** `HttpsTransport` is the only network code. It speaks HTTPS to the three services and refuses every other address. As long as no service is connected or being connected, clearpass opens no connection.
- **Off until switched on.** The first time, clearpass says that a copy then lies with the service and is only as safe as the master password.
- **Saved means confirmed.** A backup counts only if the service reports the right size and, where it has one, the right checksum. Only then are old ones deleted, and only those of the same vault on the same installation. The last 10 stay.
- **Restoring never overwrites.** It always makes a new vault file, byte for byte like the backup.
- **A failed backup never holds up saving.** It is shown with the time of the last good one and tried again.

## What is uploaded

The state that was last confirmed in the vault file. The copies on the device are not enough: they hold what was there *before* each save, so the last change would always be missing.

## Sign-in

Koofr and Dropbox sign in through the browser, Dropbox with PKCE. The tokens are encrypted with a key of the Android keystore and lie outside of every backup. For Google, Play services keep them. Dropbox and Google Drive let clearpass see only its own files. Koofr has no such limit, so its permission covers all files; clearpass touches only the folder `clearpass`. Disconnecting forgets the sign-in and leaves the backups. Opening another vault disconnects all services, because nobody agreed to have that vault there.

**Open for Koofr.** The way back is an address of our own (`eu.clearpass.app://oauth`), which any other app can claim as well. Without PKCE such an app could use the sign-in, because the client secret can be read from the app, and it would reach all files of the account. Before Koofr is offered, this has to be solved with a verified https address (App Link), or Koofr stays out.

## Android's own backup

`allowBackup` is on, but the rules let Android take a single folder. It holds one encrypted copy of the vault, and only while the user has this backup switched on. Settings, the fingerprint and the sign-ins at the services are never part of it. No backup agent of our own is needed: if there is no file, there is nothing to take. After a new installation the copy that came back waits until there is a vault again, and the first screen says that it is there. Once there is a vault, the copy moves to the backup copies on the device unless it is the same: it may be the last copy of another vault. A failed attempt to open or create a vault leaves it alone.

## Considered Options

- **WorkManager** instead of Android's JobScheduler: one more library for a single job.
- **Only sharing by hand**: needs no permission, but see above.
- **`drive.appdata`** for Google Drive: hides the backups from their owner, who could then not open them with KeePassXC.
