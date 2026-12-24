# What locking protects, and what it does not

Locking drops the open vault, the search text and every open screen from the interface and forgets the key. Opening it again needs the master password or a fingerprint. The vault file and everything clearpass keeps on the device are encrypted all the time, open or locked.

**When.** One minute after leaving the app, at once when the screen turns off, and after five minutes without a touch. Android can freeze an app in the background, so a timer alone is not enough: the deadline is checked again before anything is shown. While a file picker that clearpass opened itself is in front, there are at least 60 seconds, or nobody who locks at once could pick a file.

**An entry that is being edited** is saved when locking, as if the user had tapped save, and clearpass says so after unlocking. Otherwise a password that was just generated, and perhaps already set on the website, would be lost. The earlier version is in the history. The same happens as soon as the app goes to the background, because Android can end it there at any time. The editor stays open then, and discarding takes the entry back to what it was.

**Fingerprint.** The master password is encrypted with a key in the Android keystore. The key never leaves it, works only right after a strong (class 3) biometric check, once per check, and dies when a finger is added. The device PIN is not accepted instead. The master password is asked for after each restart and every 14 days, so that nobody forgets it, and after the clock was set back.

**Limits.**

- Memory: Java and Kotlin strings cannot be wiped. After locking, parts of the vault or the master password can stay in the memory of the process until Android reuses it. Someone who can read the memory of other apps (root, a manipulated system) is not kept out.
- An open vault is readable for whoever holds the unlocked phone.
- Accessibility services that the user switched on can read what is on the screen. A hidden password is not on the screen, not even for them, until it is shown.
- The clipboard is readable for the app in front and the keyboard until it is cleared. Clearing empties whatever is there, because Android does not tell an app in the background what it is.
- Screenshots and the list of recent apps show nothing (`FLAG_SECURE`). A camera does.
