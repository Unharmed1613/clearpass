# KDBX through kotpass, no cryptography of our own

The vault is a KDBX file, so it stays usable without clearpass. clearpass writes no cryptography itself: kotpass (MIT) reads and writes KDBX 3.1 to 4.1 and derives the key. Its license allows use in a source-available app. A trial on 22 December 2026 showed that everything KeePassXC stores survives opening and saving.

## Considered Options

- **kotpass with argon2kt** (MIT, a wrapper around the native Argon2 reference implementation) was the first plan, because we expected Argon2 in Kotlin to be too slow. On the one phone we measured, kotpass alone was about as fast and more even, so the extra dependency was dropped.
- **KeePassJava2** (Apache-2.0) is developed more actively, but its released version lacks Argon2id, and it brings much heavier dependencies to Android.
- **Code from KeePassDX or KeePassXC** is GPL and cannot be used under this project's license.

## Consequences

- kotpass has in practice one maintainer, no release since September 2025 and no known audit. We pin the version, and may have to maintain a fork.
- kotpass drops XML elements it does not know when it saves. clearpass has to detect them and warn before it first saves such a vault.
- KeePassXC tunes a new vault to one second on the computer that creates it. We estimate 4 to 9 seconds for that on a phone, for every unlock and every save. clearpass offers to lower the setting, explains that this protects a weak master password less, and changes it only when the user agrees.
