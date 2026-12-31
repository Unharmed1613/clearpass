# clearpass

A plain password manager for Android. Your passwords live in one encrypted file in the open KeePass format (KDBX), which you can also open on a computer with KeePassXC. No ads, no account, no server of our own.

**Status:** in development, nothing to install yet. The vault core and the app around it are built: create or open a vault, manage entries and folders, lock, copy, unlock with a fingerprint. Filling in passwords, import and the release come next.

Planned for version 1.0:

- Create and open KDBX vaults, with folders, search and a password generator
- Unlock with the master password or a fingerprint, lock automatically
- Fill in passwords in apps and in Chrome
- Sync through the vault file in a cloud folder, merging changes from phone and computer
- History, recycle bin and backup copies
- Import from Bitwarden, Chrome and Firefox
- Encrypted backups to your own Koofr, Google Drive or Dropbox account, off until you connect one. clearpass uses the internet for nothing else.

Terms are defined in [GLOSSARY.md](GLOSSARY.md), decisions are recorded in [docs/adr](docs/adr).

## License

The source code is public so that anyone can read and review it. It is **not open source**: using, running, building, copying, modifying or distributing it requires written permission from the rights holder, Timo Genzen. See [LICENSE](LICENSE).
