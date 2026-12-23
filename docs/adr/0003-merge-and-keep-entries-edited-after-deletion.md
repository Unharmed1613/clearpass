# Merge changed vaults, and an edit always beats a deletion

If the vault file changed since clearpass read it, clearpass merges entry by entry instead of overwriting or only warning. When both sides edited an entry, the newer version wins and the older one goes into its history. When one side permanently deleted an entry and the other edited it, the entry stays and the user is told, whichever happened first. Losing a password is worse than having to delete one twice.

This differs on purpose from KeePassXC, where the later action wins. kotpass has no merge, so clearpass implements its own, without using KeePassXC's GPL code.

## Consequences

- Both files are kept as backup copies before a merge. If merging fails, clearpass saves its version as a separate file and warns.
- Cloud folders have no file lock, so a small gap remains between the last check and the write. clearpass compares file contents, not timestamps, because providers may not report those reliably.
- An entry that KeePassXC would drop can reappear after a merge in clearpass.
- clearpass remembers the last state both sides shared. It tells which side changed an entry, so a device with a wrong clock does not push a new password into the history. If that state is missing, only the times decide, and a deleted entry comes back if the other side still has it.
- Taking an entry out of the recycle bin or moving it to another folder counts as a change here, too: it beats a permanent deletion on the other side.
- If both sides moved folders into each other, the places on the phone apply. Merging again can put such a folder elsewhere. Entries are not affected.
- clearpass does not use the functions of kotpass 0.13.0 for removing groups and cleaning up histories: the first forgets earlier deletions, the second drops versions older than a year.
- What was once confirmed in the file is not given up if the file later lacks it, for example because a cloud app put an older version back. clearpass brings it back from the copy on the device and tells the user. This also undoes a deliberate return to an older file on the computer, unless entries were deleted there normally.
- If one version is already in the other one's history, the other one is newer, whatever the times or the shared state say.
- A file that does not open is never overwritten on its own. The user can keep working with the last known state on the device and may replace the file after confirming it. If its master password was changed elsewhere, the old one therefore still opens the state on this device.
- Files that kotpass would read wrongly (protected attachments of the old format 3.1, references to attachments that kotpass merged or that are missing) are refused instead of opened with mixed-up attachments.
