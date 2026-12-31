# clearpass

A plain Android password manager. It keeps passwords in one encrypted file that belongs to the user and fills them in when signing in.

## Vault

**Vault**:
The encrypted file that holds all of the user's **Entries**. It belongs to the user and can be opened by other KeePass apps.
_Avoid_: database, safe, archive

**Entry**:
One item in the **Vault**, usually the sign-in for one website or app.
_Avoid_: record, item, account, login

**Folder**:
A named place in the **Vault** that holds **Entries** and other **Folders**. KeePass calls it a group.
_Avoid_: group (in the interface), category, tag

**History**:
The earlier versions of one **Entry**, kept inside the **Vault**.
_Avoid_: backup, log

**Recycle bin**:
The place in the **Vault** where a deleted **Entry** goes first and can be restored from.
_Avoid_: trash, archive

**Permanent deletion**:
Removing an **Entry** from the **Vault** for good, past the **Recycle bin**.
_Avoid_: delete (without saying which)

## Access

**Master password**:
The one password that opens the **Vault**. Nobody can recover it.
_Avoid_: PIN, passcode, main password

**Key file**:
A file that some **Vaults** require in addition to the **Master password**.
_Avoid_: certificate, token

**Unlock**:
Making the **Vault** readable, with the **Master password** or a fingerprint.
_Avoid_: log in, sign in (that is what an **Entry** is for)

**Lock**:
Making the **Vault** unreadable again until the next **Unlock**.
_Avoid_: log out, close

## Keeping copies in step

**Cloud folder**:
A folder the user picked that another app keeps in step with a server. clearpass itself never talks to that server.
_Avoid_: cloud account, server

**Merge**:
Combining two versions of the same **Vault** that were changed separately, **Entry** by **Entry**.
_Avoid_: sync (that is the whole process), overwrite

**Conflict**:
One **Entry** that was changed on both sides, or changed on one and **permanently deleted** on the other, since they last matched.
_Avoid_: error

**Backup copy**:
A complete earlier **Vault** file that clearpass keeps before saving.
_Avoid_: history, export

**Pending save**:
Changes the user saved that have not reached the **Vault** file in the **Cloud folder** yet. They are kept on the device and go in with the next save.
_Avoid_: draft, queue, offline copy

**Import**:
Adding **Entries** from another password manager's export file. Opening an existing **Vault** is not an import.
_Avoid_: sync, merge

## Filling in

**Linked app**:
An app that may get what an **Entry** holds, known by its package name and signature. The user links it once.
_Avoid_: trusted app, association

**Autofill**:
Filling the user name and password of an **Entry** into another app or a website.
_Avoid_: auto-type, paste
