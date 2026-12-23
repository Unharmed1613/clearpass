# clearpass MVP Teil 1 (Tresorkern) – Umsetzungsplan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Ziel:** Ein getesteter Kern, der KeePass-Tresore anlegt, öffnet, ändert, zusammenführt und speichert, ohne dass je ein Passwort still verloren geht.

**Aufbau:** Alles ist Kotlin ohne Android-Klassen und läuft als Test auf dem PC. `Vault` ist unveränderlich, jede Änderung ergibt einen neuen `Vault`. Dateizugriff steckt hinter der Schnittstelle `VaultFile`, die Teil 2 für Androids Cloud-Ordner umsetzt.

**Technik:** Kotlin 2.4.21, AGP 9.5.3, Gradle 9.9.3, Compose-BOM 2026.12.00, kotpass 0.13.0, okio 3.15.0, kotlinx-coroutines 1.10.2, JUnit 4.13.2.

**Spec:** `clearpass-funktionen.md` und `clearpass-entscheidungen.md` im Projektordner; im Repo [GLOSSARY.md](../../../GLOSSARY.md), [ADR 0001](../../adr/0001-kdbx-through-kotpass-no-own-cryptography.md), [0002](../../adr/0002-no-internet-permission-sync-through-files.md), [0003](../../adr/0003-merge-and-keep-entries-edited-after-deletion.md). Einordnung: [Überblick](2026-12-23-mvp-ueberblick.md).

## Global Constraints

- Paket und Namespace `eu.clearpass.app`, Debug `eu.clearpass.app.debug` mit dem Namen „dev clearpass“; minSdk 26, targetSdk 36, compileSdk 37.1, Java 17.
- Keine Berechtigung `android.permission.INTERNET`. Keine eigene Kryptografie.
- kotpass fest auf 0.13.0. Kein Code aus KeePassDX, KeePassXC oder Keepass2Android (GPL).
- `decodeFromXml` nie verwenden. Einträge nur mit `withHistory` ändern.
- Zeiten im Tresor auf ganze Sekunden kürzen, KDBX speichert nicht genauer.
- Nie Passwörter, Titel oder Dateiinhalte protokollieren. Fehlermeldungen enthalten keine Tresordaten.
- Nur Test-Tresore mit erfundenen Passwörtern, unter `app/src/test/resources/vaults/`.
- Code, Kommentare und Commits auf Englisch, Begriffe nach `GLOSSARY.md` (Folder, nicht Group).
- Commit-Autor `Timo Genzen <328656559+Unharmed1613@users.noreply.github.com>`.
- Emulator nur `emulator-5582`, immer mit `-s`.

## Review Focus

1. Das Hauptpasswort wurde am PC geändert, das Handy hat noch ungespeicherte Änderungen: nichts überschreiben, Änderungen behalten, nach dem neuen Passwort fragen. → Task 9
2. Die Cloud-App liefert eine leere oder halbe Datei: nicht als leeren Tresor behandeln und nicht überschreiben. → Task 9
3. Die App wird beendet oder ist offline, bevor die Datei im Cloud-Ordner steht: Beim nächsten Öffnen sind die Änderungen da. → Task 9
4. Ein Ordner wurde am PC gelöscht, auf dem Handy kam ein Eintrag hinein: Ordner und Eintrag bleiben. → Task 7
5. Beide Seiten ändern denselben Eintrag in derselben Sekunde: Beide Fassungen bleiben erhalten, eine davon im Verlauf. → Task 7

## Dateien

Unter `app/src/main/java/eu/clearpass/app/`, Tests im gleichen Pfad unter `app/src/test/java/`:

| Datei | Aufgabe |
| --- | --- |
| `vault/Vault.kt` | Der geöffnete Tresor, lesender Zugriff |
| `vault/VaultCodec.kt` | Bytes ↔ `Vault`, neuer Tresor, Fehlerarten |
| `vault/UnknownXml.kt` | XML-Elemente finden, die kotpass löschen würde |
| `vault/VaultEdit.kt` | Einträge, Ordner, Papierkorb, Verlauf ändern |
| `vault/VaultSearch.kt` | Suche |
| `vault/KdfTuning.kt` | Rechenaufwand fürs Entsperren einstellen |
| `generate/PasswordGenerator.kt` | Passwörter und Wortfolgen |
| `merge/VaultMerge.kt` | Zwei Fassungen zusammenführen |
| `store/VaultFile.kt`, `store/VaultStorage.kt` | Tresordatei; Arbeitsdateien und Sicherungen in der App |
| `store/VaultStore.kt` | Ablauf beim Öffnen und Speichern |
| `MainActivity.kt`, `ui/theme/Theme.kt` | Leerer Startbildschirm, ersetzt Teil 2 |

---

### Task 1: Projektgerüst, Tresor öffnen und anlegen

**Files:**
- Create: Gradle-Dateien, Wrapper und `keystore/debug.keystore` nach dem Vorbild `C:\Users\localuser\code\clearsum`, ohne Room und KSP, mit kotpass, okio und coroutines
- Create: `AndroidManifest.xml`, `MainActivity.kt`, `ui/theme/Theme.kt` (Farben aus clearsum, `ClearPassTheme`), `values/strings.xml`, `values-de/strings.xml`, `src/debug/res/values/strings.xml`
- Create: `vault/Vault.kt`, `vault/VaultCodec.kt`; Test `vault/VaultCodecTest.kt`, `TestVaults.kt`
- Create: `app/src/test/resources/vaults/` mit `keepassxc.kdbx`, `argon2d.kdbx`, `v3.kdbx`, `unknown-xml.kdbx` (Kopien von `a`, `Argon2d`, `v3`, `unbekannt` aus `C:\Users\localuser\code\clearpass-versuch\vaults`, Passwort `nur-ein-Test-Passwort`)

**Interfaces:**

```kotlin
class Vault internal constructor(internal val db: KeePassDatabase, val unknownElements: Set<String> = emptySet()) {
    val root: Group
    val recycleBinId: UUID?            // null if disabled or not created yet
    val credentials: Credentials
    fun entry(id: UUID): Entry?        // everywhere, including the recycle bin
    fun folder(id: UUID): Group?
    fun folderOf(entryId: UUID): Group?
    fun isInRecycleBin(id: UUID): Boolean
    internal fun with(db: KeePassDatabase): Vault   // keeps unknownElements
}
sealed interface OpenError {
    object WrongPasswordOrDamaged : OpenError; object NotAVault : OpenError; object UnsupportedVersion : OpenError }
class VaultException(val error: OpenError) : Exception()
object VaultCodec {
    fun credentials(masterPassword: String): Credentials
    fun create(name: String, credentials: Credentials, kdf: KdfParameters.Argon2): Vault
    fun decode(bytes: ByteArray, credentials: Credentials): Vault   // throws VaultException
    fun encode(vault: Vault): ByteArray
}
```

- [x] **Step 1:** Gerüst anlegen. Manifest: `allowBackup="false"` und `data_extraction_rules.xml`, die Cloud-Backup und Geräteumzug für alle Bereiche ausschließt; Icon `@mipmap/ic_launcher` liegt schon im Repo. `gradlew :app:assembleDebug` → BUILD SUCCESSFUL.
- [x] **Step 2:** Tests schreiben:

```kotlin
@Test fun opensVaultsFromAllVersions()      // keepassxc, argon2d, v3: entry "Testbank" exists
@Test fun wrongPassword()                   // v4 and v3 -> WrongPasswordOrDamaged
@Test fun truncatedOrChangedFile()          // 2/3 of the bytes; one byte +1 in the middle -> VaultException, never a Vault
@Test fun emptyOrForeignFile()              // ByteArray(0) and "hello" -> NotAVault
@Test fun createdVaultOpensAgain()          // umlauts and emoji in name and password; version 4.x; recycle bin enabled
@Test fun roundTripKeepsEverything()        // decode -> encode -> decode: content equal for all three files
```

- [x] **Step 3:** `gradlew :app:testDebugUnitTest --tests '*VaultCodecTest'` → FAIL (Klassen fehlen).
- [x] **Step 4:** Umsetzen. `FormatError.UnknownFormat` und Dateien unter 12 Bytes → `NotAVault`, `FormatError.UnsupportedVersion` → `UnsupportedVersion`, jede andere Ausnahme beim Lesen → `WrongPasswordOrDamaged`. `VaultException` trägt keine Ursache, weil deren Text Tresordaten enthalten kann. Neue Tresore mit `KeePassDatabase.Ver4x.create`.
- [x] **Step 5:** Tests erneut → PASS.
- [x] **Step 6:** Commit `feat: open and create vaults`.

### Task 2: Unbekannte Daten erkennen

**Files:** Create `vault/UnknownXml.kt`, Test `vault/UnknownXmlTest.kt`; Modify `vault/VaultCodec.kt`

**Interfaces:** Produces `class UnknownXmlDetector : XmlContentParser { val found: Set<String> }`, Einträge als `Parent/Element`, zum Beispiel `Entry/UnbekanntesFeld`. `VaultCodec.decode` füllt damit `Vault.unknownElements`.

- [x] **Step 1:** Tests schreiben:

```kotlin
@Test fun findsUnknownElement()        // unknown-xml.kdbx -> setOf("Entry/UnbekanntesFeld")
@Test fun knownVaultsAreClean()        // keepassxc, argon2d, v3 -> emptySet()
@Test fun createdVaultIsClean()
@Test fun reportsNamesNeverValues()    // "bleibt?" appears nowhere in unknownElements
```

- [x] **Step 2:** Tests laufen lassen → FAIL.
- [x] **Step 3:** Umsetzen: XML-Bytes lesen, mit SAX (`javax.xml.parsers`) alle Paare aus Eltern- und Elementname sammeln, gegen eine feste Liste der Elemente aus KDBX 3.1 bis 4.1 prüfen, dann an `DefaultXmlContentParser` weitergeben. Externe Entitäten nie laden (`resolveEntity` liefert leere Quelle). Die Liste aus der KDBX-Beschreibung auf keepass.info und den `xml`-Klassen von kotpass aufbauen: Bekannt ist nur, was kotpass auch wieder schreibt.
- [x] **Step 4:** Tests → PASS. Commit `feat: detect data that saving would drop`.

### Task 3: Einträge und Ordner bearbeiten

**Files:** Create `vault/VaultEdit.kt`, Test `vault/VaultEditTest.kt`

**Interfaces:**

```kotlin
data class EntryDraft(val title: String, val userName: String, val password: String, val url: String, val notes: String)
fun Entry.toDraft(): EntryDraft
fun Vault.addEntry(folderId: UUID, draft: EntryDraft, now: Instant): Pair<Vault, UUID>
fun Vault.editEntry(id: UUID, draft: EntryDraft, now: Instant): Vault        // unchanged draft -> same Vault
fun Vault.restoreVersion(id: UUID, historyIndex: Int, now: Instant): Vault   // current version goes into the history
fun Vault.moveEntry(id: UUID, folderId: UUID, now: Instant): Vault
fun Vault.recycleEntry(id: UUID, now: Instant): Vault                        // creates the bin if needed
fun Vault.restoreEntry(id: UUID, now: Instant): Vault                        // previous folder, else root
fun Vault.deleteEntryForever(id: UUID, now: Instant): Vault
fun Vault.addFolder(parentId: UUID, name: String, now: Instant): Pair<Vault, UUID>
fun Vault.renameFolder(id: UUID, name: String, now: Instant): Vault
fun Vault.moveFolder(id: UUID, parentId: UUID, now: Instant): Vault          // into itself or a subfolder -> IllegalArgumentException
fun Vault.recycleFolder(id: UUID, now: Instant): Vault
fun Vault.emptyRecycleBin(now: Instant): Vault
```

- [x] **Step 1:** Tests schreiben, jeweils nach Speichern und erneutem Öffnen geprüft:

```kotlin
@Test fun editKeepsOldPasswordInHistory()     // history.last().password == old, lastModificationTime == now
@Test fun editKeepsUnknownFields()            // otp, KPEX_PASSKEY_*, attachments, tags and icon of the test entry unchanged
@Test fun unchangedEditAddsNoHistory()
@Test fun passwordStaysProtected()            // EntryValue.Encrypted after add and edit
@Test fun restoreVersionIsUndoable()          // the replaced version is in the history
@Test fun recycleCreatesBinAndMoves()         // no DeletedObject, locationChanged == now
@Test fun restoreGoesBackToOldFolder()        // and to the root if that folder is gone
@Test fun deleteForeverLeavesTombstone()      // DeletedObject(id, now)
@Test fun emptyBinLeavesTombstonesForAll()    // nested folders and entries included, bin itself stays
@Test fun folderCannotMoveIntoItself()
@Test fun rootAndBinCannotBeRecycled()        // IllegalArgumentException
@Test fun historyRespectsVaultLimit()         // historyMaxItems = 10, 12 edits -> 10 versions, newest kept
```

- [x] **Step 2:** Tests laufen lassen → FAIL.
- [x] **Step 3:** Umsetzen mit den kotpass-Funktionen aus `database.modifiers` (`modifyEntry` + `withHistory`, `moveEntry`, `removeEntry`, `cleanupHistory` …). Zeiten danach selbst setzen, damit `now` gilt. Einträge und Ordner, die in den Papierkorb gehen, merken sich `previousParentGroup`. Leere Felder als leeren Text speichern, nicht weglassen.
- [x] **Step 4:** Tests → PASS. Commit `feat: edit entries and folders with history and recycle bin`.

### Task 4: Suche

**Files:** Create `vault/VaultSearch.kt`, Test `vault/VaultSearchTest.kt`

**Interfaces:** Produces `fun Vault.search(query: String): List<Entry>`

- [x] **Step 1:** Tests schreiben:

```kotlin
@Test fun findsInTitleUserUrlNotes()
@Test fun neverFindsByPasswordOrCustomField()
@Test fun allWordsMustMatchInAnyField()    // "bank timo" matches title "Testbank", user "timo"
@Test fun ignoresCaseAndAccents()          // "muller" finds "Müller", "MÜLLER" too
@Test fun skipsRecycleBin()
@Test fun titleMatchesComeFirst()          // then alphabetical by title
@Test fun blankQueryReturnsNothing()
```

- [x] **Step 2:** → FAIL. **Step 3:** Umsetzen; Vergleich über `Normalizer.Form.NFD` ohne Akzente und `lowercase(Locale.ROOT)`. **Step 4:** → PASS. Commit `feat: search entries`.

### Task 5: Passwortgenerator

**Files:** Create `generate/PasswordGenerator.kt`, `app/src/main/res/raw/words_en.txt`, `words_de.txt`, `docs/third-party.md`; Test `generate/PasswordGeneratorTest.kt`

**Interfaces:**

```kotlin
data class PasswordOptions(val length: Int = 20, val upper: Boolean = true, val lower: Boolean = true,
    val digits: Boolean = true, val symbols: Boolean = true, val avoidLookalikes: Boolean = false)   // length 8..128
data class PassphraseOptions(val words: Int = 6, val separator: String = "-", val capitalize: Boolean = false)  // words 4..12
class PasswordGenerator(private val random: SecureRandom = SecureRandom()) {
    fun password(options: PasswordOptions): String
    fun passphrase(options: PassphraseOptions, wordList: List<String>): String
}
```

- [x] **Step 1:** Wortlisten holen, je 7776 Wörter, ohne Würfelzahlen: Englisch [EFF](https://www.eff.org/files/2016/07/18/eff_large_wordlist.txt) (CC BY 4.0 laut eff.org/copyright, für die Liste nicht eigens genannt), Deutsch [de-7776-v1.txt](https://github.com/dys2p/wordlists-de) (CC0). Quelle und Lizenz beider Listen und von kotpass (MIT) in `docs/third-party.md` eintragen; Teil 2 zeigt sie in der App.
- [x] **Step 2:** Tests schreiben:

```kotlin
@Test fun hasRequestedLengthAndEveryChosenKind()   // 1000 runs, also for length 8
@Test fun avoidsLookalikes()                       // none of "O0Il1|"
@Test fun noKindChosenIsRejected()                 // IllegalArgumentException
@Test fun usesAllCharactersEvenly()                // 100000 characters, each within 20 % of the mean
@Test fun passphraseUsesListAndSeparator()
@Test fun wordListsAreComplete()                   // 7776 each, no duplicates, no blanks, lower case
```

- [x] **Step 3:** → FAIL. **Step 4:** Umsetzen: nur `SecureRandom.nextInt(bound)`, kein Modulo. Fehlt nach dem Ziehen eine gewählte Zeichenart, das ganze Passwort neu ziehen. **Step 5:** → PASS. Commit `feat: generate passwords and passphrases`.

### Task 6: Rechenaufwand fürs Entsperren

**Files:** Create `vault/KdfTuning.kt`, Test `vault/KdfTuningTest.kt`

**Interfaces:**

```kotlin
object KdfTuning {
    const val TARGET_MILLIS = 1000L
    const val SLOW_MILLIS = 3000L
    const val MEMORY_BYTES = 64L * 1024 * 1024
    const val MIN_ROUNDS = 3L
    fun newParameters(rounds: Long): KdfParameters.Argon2                 // Argon2id, 64 MiB, 2 threads, fresh 32-byte salt
    fun roundsFor(measuredMillis: Long, measuredRounds: Long): Long       // scaled to TARGET_MILLIS, at least MIN_ROUNDS
    fun measure(): Long                                                   // millis for MIN_ROUNDS on this device
    fun isSlow(vault: Vault, unlockMillis: Long): Boolean                 // Argon2 and more than SLOW_MILLIS
}
fun Vault.withFasterUnlock(rounds: Long): Vault                           // never raises the current cost
```

- [x] **Step 1:** Tests schreiben:

```kotlin
@Test fun scalesRounds()                   // 300 ms for 3 rounds -> 10
@Test fun neverBelowMinimum()              // 5000 ms for 3 rounds -> 3; 0 ms measured does not crash
@Test fun fasterUnlockKeepsPasswordAndContent()
@Test fun fasterUnlockNeverRaisesCost()    // vault with 2 rounds stays as it is
@Test fun aesVaultIsNeverOffered()         // v3.kdbx -> isSlow == false
```

- [x] **Step 2:** → FAIL. **Step 3:** Umsetzen; `measure()` legt einen leeren Tresor an und stoppt das Öffnen, der zweite Lauf zählt. **Step 4:** → PASS. Commit `feat: tune unlock cost`.

Die Grenze von 3 Sekunden ist eine Annahme dieses Plans. Festgelegt ist nur das Ziel von etwa 1 Sekunde.

### Task 7: Zusammenführen

**Files:** Create `merge/VaultMerge.kt`, Test `merge/VaultMergeTest.kt`

**Interfaces:**

```kotlin
enum class NoticeKind { EDITED_ON_BOTH, KEPT_DESPITE_DELETION }
data class MergeNotice(val kind: NoticeKind, val entryId: UUID, val title: String)
data class MergeResult(val vault: Vault, val notices: List<MergeNotice>)
/** [base] is the last state both sides shared, null if unknown. */
fun mergeVaults(local: Vault, remote: Vault, base: Vault?): MergeResult
```

**Regeln:**

| Fall | Ergebnis |
| --- | --- |
| Eintrag auf beiden Seiten | Fassung mit neuerer `lastModificationTime` gilt, bei Gleichstand die lokale. Verläufe vereinigen, die unterlegene Fassung kommt hinein, falls sie fehlt. |
| Seit `base` auf beiden Seiten geändert | wie oben, Hinweis `EDITED_ON_BOTH` |
| Eintrag nur auf einer Seite, auf der anderen kein Löschvermerk | bleibt |
| Endgültig gelöscht, andere Seite seit `base` unverändert | gelöscht, Löschvermerk bleibt |
| Endgültig gelöscht, andere Seite seit `base` geändert oder `base` unbekannt | bleibt, Löschvermerk weg, Hinweis `KEPT_DESPITE_DELETION`, egal was zuerst war |
| Verschoben, auch in den Papierkorb | Ort mit neuerem `locationChanged` gilt. Änderungen am Inhalt bleiben in jedem Fall. |
| Ordner | Name und Ort wie bei Einträgen. Ein gelöschter Ordner bleibt, wenn noch etwas darin ist. |
| Ordner würden sich gegenseitig enthalten | lokaler Ort gilt |
| Jede Seite hat einen eigenen Papierkorb | der mit neuerem `recycleBinChanged` gilt, Inhalt des anderen kommt hinein |
| Name, Beschreibung, Einstellungen des Tresors | je Feld die neuere Fassung |
| Anhänge, Symbole, `customData`, Löschvermerke | vereinigen, bei gleichem Schlüssel die neuere |
| Hauptpasswort, Verschlüsselung | von der Seite mit neuerem `masterKeyChanged`, bei Gleichstand von `remote` |

`unknownElements` beider Seiten vereinigen.

- [x] **Step 1:** Tests schreiben. Hilfsfunktion `diverge(base, local = {…}, remote = {…})` baut beide Fassungen und prüft nach jedem Fall, dass kein Passwort aus `local` oder `remote` fehlt, außer bei gewollter Löschung.

```kotlin
@Test fun identicalVaultsStayIdentical()                    // no notice, no extra history
@Test fun changesToDifferentEntriesAreBothKept()
@Test fun newerEditWinsOlderGoesToHistory()                 // both directions, EDITED_ON_BOTH
@Test fun oneSidedEditGivesNoNotice()
@Test fun editsInTheSameSecondKeepBothVersions()
@Test fun unchangedEntryStaysDeleted()
@Test fun editBeatsLaterDeletion()                          // edit 10:00, deletion 11:00 -> kept, notice
@Test fun editBeatsEarlierDeletion()                        // deletion 10:00, edit 11:00 -> kept, notice
@Test fun deletionWithoutBaseKeepsEntry()
@Test fun moveAndEditAreCombined()
@Test fun editedEntryInRecycleBinKeepsTheEdit()
@Test fun deletedFolderWithNewEntryStays()
@Test fun foldersMovedIntoEachOther()                       // no loop, every entry reachable once
@Test fun twoRecycleBinsBecomeOne()
@Test fun attachmentsFromBothSidesOpen()
@Test fun newMasterPasswordWins()
@Test fun mergeTwiceChangesNothingMore()                    // merge(result, remote, base) has the same content
@Test fun mergedVaultSurvivesSaving()                       // encode -> decode equal
```

- [x] **Step 2:** → FAIL.
- [x] **Step 3:** Umsetzen: beide Bäume in Tabellen `UUID → Element + Elternordner` auflösen, je Element nach den Regeln entscheiden, dann den Baum von der lokalen Wurzel neu aufbauen. Was keinen gültigen Elternordner hat, kommt in die Wurzel. Haben die Tresore verschiedene Wurzel-UUIDs, gelten beide Wurzeln als dieselbe. „Geändert“ heißt: andere `lastModificationTime` oder andere Felder als in `base`.
- [x] **Step 4:** → PASS.
- [x] **Step 5:** Zufallstest ergänzen: `@Test fun randomEditsNeverLosePasswords()`, 300 Läufe mit festem Startwert, je 1 bis 10 zufällige Änderungen aus Task 3 pro Seite, geprüft mit der Regel aus Step 1. → PASS.
- [x] **Step 6:** Commit `feat: merge vaults without losing passwords`.

### Task 8: Arbeitsdateien und Sicherungskopien

**Files:** Create `store/VaultFile.kt`, `store/VaultStorage.kt`, Test `store/VaultStorageTest.kt`

**Interfaces:**

```kotlin
/** The vault file in the cloud folder. Both calls throw IOException. */
interface VaultFile { suspend fun read(): ByteArray; suspend fun write(bytes: ByteArray) }

data class BackupCopy(val file: File, val savedAt: Instant)
class VaultStorage(private val dir: File, private val maxBackups: Int = 10) {
    var base: ByteArray?       // last state shared with the cloud folder
    var pending: ByteArray?    // saved by the user, not yet confirmed there; null deletes it
    fun addBackup(bytes: ByteArray, now: Instant)
    fun backups(): List<BackupCopy>    // newest first
}
```

Alle Dateien sind verschlüsselte Tresore, nie Klartext: `base.kdbx`, `pending.kdbx`, `backups/2026-12-23T18-04-05Z.kdbx`.

- [x] **Step 1:** Tests schreiben:

```kotlin
@Test fun keepsTenNewestBackups()
@Test fun sameContentIsNotBackedUpTwiceInARow()
@Test fun twoBackupsInOneSecondBothStay()
@Test fun leftoverTempFileIsIgnored()        // half-written "pending.kdbx.tmp" -> pending == null
@Test fun failedWriteKeepsOldFile()
```

- [x] **Step 2:** → FAIL. **Step 3:** Umsetzen: in `.tmp` schreiben, `fd.sync()`, dann `Files.move` mit `ATOMIC_MOVE` und `REPLACE_EXISTING`. Alte Sicherungen erst löschen, wenn die neue steht. **Step 4:** → PASS. Commit `feat: keep backup copies and pending saves`.

### Task 9: Öffnen und Speichern

**Files:** Create `store/VaultStore.kt`, Test `store/VaultStoreTest.kt` mit `FakeVaultFile` (Inhalt, offline, abgeschnittenes Schreiben, Änderung zwischen zwei Lesezugriffen)

**Interfaces:**

```kotlin
enum class KeepReason { UNREACHABLE, REMOTE_PASSWORD_CHANGED, REMOTE_DAMAGED, WRITE_NOT_CONFIRMED, MERGE_FAILED, STILL_CHANGING, UNKNOWN_DATA }
sealed interface SaveResult {
    data class Saved(val vault: Vault, val notices: List<MergeNotice>) : SaveResult
    data class KeptOnDevice(val vault: Vault, val reason: KeepReason) : SaveResult }   // changes are safe in `pending`
data class Opened(val vault: Vault, val notices: List<MergeNotice>, val offline: Boolean, val needsSave: Boolean,
    val pendingNeedsOldPassword: Boolean)
class VaultStore(file: VaultFile, storage: VaultStorage, clock: Clock, io: CoroutineDispatcher = Dispatchers.IO) {
    suspend fun open(masterPassword: String): Opened                       // throws VaultException, IOException
    suspend fun save(vault: Vault, acceptUnknownLoss: Boolean = false): SaveResult
    suspend fun saveWithNewPassword(vault: Vault, newMasterPassword: String): SaveResult   // after REMOTE_PASSWORD_CHANGED
    suspend fun recoverPending(vault: Vault, oldMasterPassword: String): Opened            // after pendingNeedsOldPassword
    fun discardPending()                                                                   // moves it to the backups
}
```

**Speichern, in dieser Reihenfolge:**

1. Enthält der Tresor unbekannte Daten und fehlt die Zustimmung: `UNKNOWN_DATA`, nichts schreiben. Einzige Ausnahme, bei der `pending` nicht angelegt wird; der Tresor bleibt offen.
2. Tresor nach `pending` schreiben.
3. Datei lesen. Nicht erreichbar → `UNREACHABLE`. Gelesene Bytes sichern.
4. Gleicher SHA-256 wie `base` → eigenen Stand nehmen. Sonst entschlüsseln und zusammenführen, vorher auch den eigenen Stand sichern. Leer oder kein Tresor → `REMOTE_DAMAGED`. Lässt sich die Datei mit dem eigenen Hauptpasswort nicht öffnen → `REMOTE_PASSWORD_CHANGED`. Hat die andere Seite unbekannte Daten → wie Schritt 1.
5. Fertigen Stand verschlüsseln, Datei noch einmal lesen. Hat sie sich seit Schritt 3 geändert, zurück zu Schritt 3, höchstens 3 Mal, dann `STILL_CHANGING`.
6. Schreiben, zurücklesen, vergleichen. Abweichung → `WRITE_NOT_CONFIRMED`.
7. `base` auf die geschriebenen Bytes setzen, `pending` löschen.

Wirft das Zusammenführen eine Ausnahme: eigenen Stand als Sicherung ablegen, `MERGE_FAILED`, Datei im Cloud-Ordner nicht anfassen.

**Öffnen:**

- Datei lesen und entschlüsseln. Ohne `pending` wird `base` auf die gelesenen Bytes gesetzt.
- Mit `pending`: mit dem alten `base` zusammenführen, `needsSave = true`. `base` und `pending` bleiben unverändert, bis das Speichern bestätigt ist, sonst gingen nach einem Absturz Löschungen und Änderungen durcheinander.
- Passt das Hauptpasswort zur Datei, aber nicht zu `pending`: `pendingNeedsOldPassword = true`. `recoverPending` entschlüsselt `pending` und `base` mit dem alten Passwort und führt zusammen. Bis dahin lehnt `save` mit `IllegalStateException` ab, damit `pending` nicht überschrieben wird.
- Datei nicht erreichbar: `pending`, sonst `base` öffnen, `offline = true`.

Alle Aufrufe laufen nacheinander (`Mutex`), weil später auch der Autofill-Dienst speichert.

- [x] **Step 1:** Tests schreiben:

```kotlin
@Test fun plainSaveWritesAndBacksUpPreviousFile()
@Test fun changedFileIsMerged()                        // both edits in the file, both versions in backups()
@Test fun offlineSaveSurvivesRestart()                 // UNREACHABLE, new VaultStore on same storage: open() has the edit, needsSave
@Test fun offlineOpenUsesLastKnownState()
@Test fun truncatedWriteIsNoticed()                    // WRITE_NOT_CONFIRMED, pending still there, next save repairs the file
@Test fun emptyRemoteFileIsNotOverwritten()            // REMOTE_DAMAGED; half a file: also not overwritten
@Test fun changedMasterPasswordKeepsEdits()            // REMOTE_PASSWORD_CHANGED, file untouched, saveWithNewPassword merges
@Test fun oldPendingSurvivesPasswordChangeAndRestart() // pendingNeedsOldPassword, save refuses, recoverPending has both edits
@Test fun crashBetweenOpenAndSaveKeepsBase()           // open() twice with pending: same result, deletions stay deleted
@Test fun changeDuringSaveIsMergedToo()                // FakeVaultFile changes between step 3 and 5
@Test fun endlessChangesGiveUp()                       // STILL_CHANGING after 3 rounds
@Test fun failedMergeLeavesFileAlone()                 // merge function injected through an internal constructor
@Test fun unknownDataNeedsConsent()                    // nothing written; with consent the backup still has the element
@Test fun parallelSavesDoNotLoseEdits()                // two coroutines, different entries
```

- [x] **Step 2:** → FAIL. **Step 3:** Umsetzen. **Step 4:** → PASS. **Step 5:** Commit `feat: open and save vaults safely`.

### Task 10: Gegenprobe und Unterlagen

**Files:** Create `app/src/test/java/eu/clearpass/app/KeePassXcCheckTest.kt`; Modify `README.md`, `GLOSSARY.md`, `docs/adr/0003-…md`; im Projektordner `clearpass-funktionen.md`, `clearpass-entscheidungen.md`, `clearpass.md`

- [x] **Step 1:** Test, der nur läuft, wenn die Umgebungsvariable `KEEPASSXC_CLI` auf `keepassxc-cli.exe` zeigt (`assumeTrue`): einen Tresor mit clearpass anlegen, ändern und zusammenführen, dann mit `keepassxc-cli export` lesen und Titel, Benutzernamen, Passwörter und Verlauf vergleichen. KeePassXC 2.8.0 lag beim Versuch vom 22.12. vor, ist aber nicht unter `C:\Program Files` installiert; den Pfad vorher klären. → PASS, nicht übersprungen.
- [x] **Step 2:** Alle Tests: `gradlew :app:testDebugUnitTest :app:lintDebug` → BUILD SUCCESSFUL, 0 Fehler.
- [x] **Step 3:** `gradlew :app:assembleRelease`, dann mit `aapt2 dump permissions` prüfen: kein `INTERNET`.
- [ ] **Step 4:** Debug-Version auf `emulator-5582` installieren und starten: leerer Startbildschirm, kein Absturz. „dev clearpass“ auf den Startbildschirm legen, per Screenshot prüfen.
- [x] **Step 5:** ADR 0003 ergänzen: clearpass merkt sich den letzten gemeinsamen Stand, und fehlt er, bleibt ein gelöschter Eintrag erhalten. `GLOSSARY.md` um **Pending save** ergänzen. README-Status anpassen. Projektunterlagen nachführen.
- [ ] **Step 6:** Commit `docs: record the vault core`. Danach `C:\Users\localuser\code\clearpass-versuch` nur nach Timos Zustimmung löschen.

---

**Fertig ist Teil 1,** wenn alle Tests grün sind, KeePassXC einen von clearpass zusammengeführten Tresor vollständig liest und die leere App im Emulator startet.
