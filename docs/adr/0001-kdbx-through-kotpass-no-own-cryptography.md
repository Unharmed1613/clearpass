# KDBX through kotpass, no cryptography of our own

The vault is a KDBX file, so it stays usable without clearpass. clearpass writes no cryptography itself: kotpass (MIT) reads and writes KDBX 3.1 to 4.1, and argon2kt (MIT, a wrapper around the Argon2 reference implementation) replaces kotpass's Kotlin version of Argon2, which we expect to be too slow on phones. Both licenses allow use in a source-available app.

## Considered Options

- **KeePassJava2** (Apache-2.0) is developed more actively, but its released version lacks Argon2id, and it brings much heavier dependencies to Android.
- **Code from KeePassDX or KeePassXC** is GPL and cannot be used under this project's license.

## Consequences

- kotpass has in practice one maintainer, no release since September 2025 and no known audit. We pin the version, and may have to maintain a fork.
- kotpass keeps custom fields, which is where KeePassXC stores one-time codes and passkeys. It probably drops XML elements it does not know. Round-trip tests with KeePassXC files must settle this before clearpass writes to a vault it did not create.
