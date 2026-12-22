# Merge changed vaults, and an edit always beats a deletion

If the vault file changed since clearpass read it, clearpass merges entry by entry instead of overwriting or only warning. When both sides edited an entry, the newer version wins and the older one goes into its history. When one side permanently deleted an entry and the other edited it, the entry stays and the user is told, whichever happened first. Losing a password is worse than having to delete one twice.

This differs on purpose from KeePassXC, where the later action wins. kotpass has no merge, so clearpass implements its own, without using KeePassXC's GPL code.

## Consequences

- Both files are kept as backup copies before a merge. If merging fails, clearpass saves its version as a separate file and warns.
- Cloud folders have no file lock, so a small gap remains between the last check and the write. clearpass compares file contents, not timestamps, because providers may not report those reliably.
- An entry that KeePassXC would drop can reappear after a merge in clearpass.
