# Registering clearpass with the cloud services

A service appears in the app once its values are in `CloudConfig.REGISTERED` (`app/src/main/java/eu/clearpass/app/cloud/CloudConfig.kt`). None of the values is a secret. The debug build has a package of its own, `eu.clearpass.app.debug`, so it needs its own entries. The registrations of other clear apps must not be used: the services show the name of the app and tie its folder to them.

## Koofr

app.koofr.net › Preferences › Developer › OAuth applications

- Redirect URIs: `eu.clearpass.app://oauth/koofr`, `eu.clearpass.app.debug://oauth/koofr`
- Scopes: `mounts.read`, `files.read`, `files.edit`
- First find out whether Koofr accepts an https address (App Link) as redirect. With the addresses above another app could take over the sign-in, see ADR 0005.
- Koofr has to approve the app for public use. Ask early.
- Values: `koofrClientId`, `koofrClientSecret`

## Dropbox

dropbox.com/developers › App Console › Create app

- Scoped access, access type "App folder", name clearpass
- Permissions: `files.metadata.read`, `files.content.read`, `files.content.write`
- Redirect URIs: `eu.clearpass.app://oauth/dropbox`, `eu.clearpass.app.debug://oauth/dropbox`
- Allow public clients (PKCE), and enable additional users: until then only the owner's account can connect.
- Value: `dropboxAppKey` (the app secret is not needed)

## Google Drive

console.cloud.google.com, in a project of its own

- Enable the Google Drive API
- Consent screen: external, in production, scope `https://www.googleapis.com/auth/drive.file`. No logo, as that calls for a review by Google.
- One OAuth client of type Android for each package and signing key, with its SHA-1: `eu.clearpass.app` with the key of Google Play's app signing, and `eu.clearpass.app.debug` with `keystore/debug.keystore`
- Value: `googleRegistered = true`
