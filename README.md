# clearpass

A plain password manager for Android. Your passwords live in one encrypted file in the open KeePass format (KDBX), which you can also open on a computer with KeePassXC. No ads, no account, no server of our own.

**Status:** version 1.0 is built and submitted to Google Play for a closed test. It is not publicly available yet. Website: <https://clearapps.eu/clearpass/>

In version 1.0:

- Create and open KDBX vaults, with folders, search and a password generator
- Unlock with the master password or a fingerprint, lock automatically
- Fill in passwords in apps and browsers, checked in Chrome and Firefox
- Sync through the vault file in a cloud folder, merging changes from phone and computer
- History, recycle bin and backup copies
- Import from Bitwarden, Chrome and Firefox
- Encrypted backups to a file, and through Android's own backup if you turn it on
- 17 languages

Planned for later: encrypted backups to your own Koofr, Google Drive or Dropbox account, off until you connect one. The code is prepared, but version 1.0 does not offer these services.

Terms are defined in [GLOSSARY.md](GLOSSARY.md), decisions are recorded in [docs/adr](docs/adr).

## License

The source code is public so that anyone can read and review it. It is **not open source**: using, running, building, copying, modifying or distributing it requires written permission from the rights holder, Timo Genzen. See [LICENSE](LICENSE).
