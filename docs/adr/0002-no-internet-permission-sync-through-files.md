# No internet permission, sync through files

**Partly replaced by [ADR 0005](0005-encrypted-backups-and-the-internet-permission.md):** clearpass has the internet permission since the cloud backup. Sync still works through files as described here.

clearpass 1.0 does not request Android's internet permission. It syncs by opening the vault file in a folder that the cloud provider's own app offers through Android's file picker, so anyone can check that clearpass has no direct way to send passwords anywhere.

## Considered Options

- **Built-in WebDAV sync** would give file versions and safer writes, but needs internet access and stored server credentials.
- **Have I Been Pwned in 1.0** would need the permission for one feature. It is planned for later, only when the user taps a button.

## Consequences

- Android offers no file lock and no version check here, so clearpass has to detect changes itself (see ADR 0003).
- Adding the leak check later gives up this promise and needs a new ADR.
