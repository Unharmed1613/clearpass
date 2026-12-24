# clearpass MVP Teil 2 (App) – Umsetzungsplan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Ziel:** clearpass ist benutzbar: Tresor anlegen oder öffnen, Einträge und Ordner verwalten, sperren, entsperren, kopieren, und alles landet sicher in der Datei im Cloud-Ordner.

**Aufbau:** Eine `VaultSession` im `Application`-Objekt hält den offenen Tresor und ist die einzige Stelle, die `VaultStore` aus Teil 1 aufruft. Sie kennt keine Android-Klassen und läuft im Test auf dem PC. Die Oberfläche (Compose, eine Activity) zeigt nur ihren Zustand. In Teil 3 nutzt der Autofill-Dienst dieselbe Session.

**Technik:** wie Teil 1, dazu `androidx.biometric:biometric` 1.4.0, `androidx.datastore:datastore-preferences` 1.3.0 und für Gerätetests `androidx.compose.ui:ui-test-junit4` und `ui-test-manifest` aus der Compose-BOM. Keine Navigationsbibliothek, kein Room, kein `material-icons-extended`: Symbole als Vektordateien (Material Symbols, Apache 2.0).

**Spec:** `clearpass-funktionen.md` und `clearpass-entscheidungen.md` im Projektordner; im Repo [GLOSSARY.md](../../../GLOSSARY.md), [ADRs](../../adr). Einordnung: [Überblick](2026-12-23-mvp-ueberblick.md). Farben und Regeln: `05 Projects/01 Vorlagen/clear-design/README.md`.

## Global Constraints

- Alle Vorgaben aus [Teil 1](2026-12-23-mvp-teil-1-tresorkern.md) gelten weiter, vor allem: keine Berechtigung `INTERNET`, kotpass 0.13.0, nichts aus dem Tresor protokollieren, nur Test-Tresore, Emulator nur `emulator-5582` mit `-s`.
- **Keine Geheimnisse in gespeicherten Zustand:** Passwörter, Entwürfe und Suchtext nie in `rememberSaveable`, Intents, DataStore oder Navigationsziele. Bildschirme bekommen nur UUIDs.
- Passwortfelder mit `SecureTextField`, `KeyboardType.Password`, ohne Autokorrektur. Die Activity setzt `importantForAutofill = NO_EXCLUDE_DESCENDANTS`, damit kein anderer Passwort-Manager das Hauptpasswort speichern will.
- Grundeinstellungen wörtlich: Sperre 1 Minute nach dem Verlassen, sofort bei ausgeschaltetem Bildschirm, nach 5 Minuten Nichtstun; Zwischenablage nach 30 Sekunden leer; Hauptpasswort nach jedem Neustart und alle 14 Tage.
- Nur Biometrie der Klasse 3 (`BIOMETRIC_STRONG`), keine Geräte-PIN als Ersatz.
- Texte in `values/strings.xml` (Englisch) und `values-de/strings.xml` (Deutsch, Du-Form, schlicht). Begriffe nach `GLOSSARY.md`. Nur `start`/`end`, nie `left`/`right`.
- Farben nur aus `LocalClearColors`. Tippflächen mindestens 48 dp. Jedes Symbol hat eine Beschreibung. Bedienbar bei Schriftgröße 200 %.
- Arbeit auf dem Zweig `teil-2-app`. Kein Push und kein Merge nach `main` ohne Timos Zustimmung.

**Befehle.** Gradle scheitert auf diesem PC ohne die erste Zeile mit „Unable to establish loopback connection“ (geprüft am 24.12.2026). Der Ordner `uds` muss vorhanden sein:

```powershell
$env:JAVA_TOOL_OPTIONS = "-Djdk.net.unixdomain.tmpdir=C:/Users/localuser/.gradle/uds"
.\gradlew testDebugUnitTest --tests '*VaultSessionTest'
.\gradlew connectedDebugAndroidTest "-Pandroid.testInstrumentationRunnerArguments.class=eu.clearpass.app.ui.SetupTest"
```

Für den zweiten Befehl vorher `$env:ANDROID_SERIAL = "emulator-5582"` setzen, weil auch das Handy und `emulator-5580` verbunden sein können.

## Review Focus

1. Die App sperrt, während ein Eintrag bearbeitet wird: Die Eingabe darf nicht weg sein. → Task 4
2. Bei „Datei neu auswählen“ wird versehentlich ein ganz anderer Tresor gewählt: Die beiden dürfen nie zusammengeführt werden. → Task 2
3. Während ein Speichern läuft (mehrere Sekunden), ändert der Nutzer den nächsten Eintrag: Beide Änderungen bleiben. → Task 4
4. Android friert die App im Hintergrund ein, Zeitgeber laufen nicht: Beim Zurückkehren ist trotzdem gesperrt, die Zwischenablage trotzdem geleert. → Task 5, Task 6
5. Das Ändern des Hauptpassworts bricht mittendrin ab: Mit dem alten oder dem neuen Passwort kommt man an alles heran. → Task 2

## In diesem Plan festgelegt (Timo kann widersprechen)

| Frage | Festlegung | Grund |
| --- | --- | --- |
| Sperre mitten im Bearbeiten | Der Entwurf wird gespeichert, als hätte man auf Speichern getippt, mit Hinweis beim nächsten Entsperren. Die alte Fassung liegt im Verlauf. | Ein gerade erzeugtes Passwort wäre sonst verloren |
| Hauptpasswort ändern | Altes Passwort noch einmal eingeben; geht nur, wenn die Datei erreichbar ist | Punkt 10 aus dem Vergleich; offline gäbe es zwei gültige Passwörter |
| Kurzes Hauptpasswort | Unter 12 Zeichen warnen, nicht verbieten. Leer ist verboten. | Der Tresor gehört dem Nutzer |
| Ein Tresor in 1.0 | „Anderen Tresor öffnen“ in den Einstellungen trennt den jetzigen, die Datei bleibt unangetastet | Mehrere Tresore sind Stufe 3 |
| Sicherungskopien | Liste mit „Kopie speichern unter …“, kein Zurückspielen in der App | Einzelne Einträge holt der Verlauf zurück; ein ganzer alter Stand würde beim Zusammenführen wieder überholt |
| Zusätzlicher Sicherungsordner | Hält ebenfalls die letzten 10; gelöscht werden nur Dateien, die clearpass selbst so benannt hat | Sonst wächst der Ordner ohne Ende |
| Eigene Felder und Anhänge | „3 weitere Felder und 1 Anhang bleiben erhalten, werden aber noch nicht angezeigt“ | Anzeigen kommt in Stufe 1 und 2 |

## Dateien

Unter `app/src/main/java/eu/clearpass/app/`:

| Datei | Aufgabe |
| --- | --- |
| `store/SafVaultFile.kt` | `VaultFile` über Androids Dateizugriff |
| `store/BackupFolder.kt` | Sicherungen in den eigenen Ordner spiegeln |
| `store/VaultStore.kt` | ergänzt: anlegen, Hauptpasswort ändern, Datei wechseln, schließen |
| `settings/AppSettings.kt`, `settings/DataStoreSettings.kt` | Einstellungen; Schnittstelle und Ablage |
| `session/VaultSession.kt`, `session/SessionState.kt` | Offener Tresor, Speichern im Hintergrund, Sperren |
| `session/AutoLock.kt`, `session/UnlockPolicy.kt` | Wann gesperrt wird; wann das Hauptpasswort nötig ist |
| `security/FingerprintKey.kt` | Hauptpasswort mit Keystore-Schlüssel ver- und entschlüsseln |
| `clipboard/SecretClipboard.kt`, `clipboard/ClipboardClearService.kt` | Kopieren und Leeren |
| `ClearPassApp.kt`, `MainActivity.kt` | Aufbau der Objekte; Fenster, Bildschirmschutz |
| `ui/Navigator.kt`, `ui/components/*.kt` | Wege zwischen Bildschirmen, gemeinsame Bausteine |
| `ui/setup`, `ui/unlock`, `ui/vault`, `ui/entry`, `ui/generator`, `ui/settings`, `ui/sync` | je ein Bildschirmbereich |
| `src/debug/…/ScreenProtection.kt`, `src/release/…/ScreenProtection.kt` | `FLAG_SECURE`; nur in der Debug-Version für Prüf-Screenshots abschaltbar |

Tests ohne Android liegen in `src/test/java`, sie laufen dort und auf dem Gerät. Tests mit Android-Klassen kommen nach `src/androidTest/java`.

---

### Task 1: Dateizugriff, mit echten Cloud-Apps geprüft

**Dieser Teil entscheidet, ob der Rest so gebaut werden kann.** Voraussetzung: Timo legt Testkonten bei Koofr und Nextcloud an und meldet sie auf `emulator-5582` in den Apps selbst an. Beide Apps sind dort am 24.12.2026 nicht installiert, Google Drive ist da. Installieren nur nach Timos Zustimmung. Bis dahin Step 1 bis 4 bauen und mit Task 2 weitermachen.

**Files:** Create `store/SafVaultFile.kt`, `src/debug/java/eu/clearpass/app/CloudProbeActivity.kt`, `src/debug/AndroidManifest.xml`; Modify `store/VaultFile.kt`; Test `src/androidTest/java/eu/clearpass/app/store/SafVaultFileTest.kt` mit einem Test-`DocumentsProvider` in `src/androidTest`; Create im Projektordner `04 Recherche/clearpass-versuch-cloud.md`

**Interfaces:**

```kotlin
interface VaultFile {
    val accessLost: Boolean get() = false   // after a failed call: the permission is gone, trying again will not help
    suspend fun read(): ByteArray
    suspend fun write(bytes: ByteArray)
}
class SafVaultFile(private val resolver: ContentResolver, val uri: Uri, private val timeoutMillis: Long = 30_000) : VaultFile {
    companion object {
        /** False if the provider grants reading only. */
        fun keepAccess(resolver: ContentResolver, uri: Uri): Boolean
        fun releaseAccess(resolver: ContentResolver, uri: Uri)
    }
}
```

- [x] **Step 1:** Zweig `teil-2-app` anlegen. Tests schreiben; der Test-Provider kann Inhalte liefern, Ausnahmen werfen und hängen:

```kotlin
@Test fun readsAndWrites()
@Test fun shorterContentReplacesLongerOne()       // 1000 bytes, then 10 -> read() returns exactly 10
@Test fun everyProviderErrorIsIOException()       // SecurityException, FileNotFoundException, IllegalStateException, null stream
@Test fun revokedPermissionIsAccessLost()         // SecurityException -> accessLost == true; plain IOException -> false
@Test fun accessLostResetsAfterSuccess()
@Test fun hangingProviderTimesOut()               // timeoutMillis = 500 -> IOException within 2 s
```

- [x] **Step 2:** `SafVaultFileTest` laufen lassen → FAIL.
- [x] **Step 3:** Umsetzen. Schreiben mit `openFileDescriptor(uri, "rwt")`, bei `IllegalArgumentException`, `UnsupportedOperationException` oder `FileNotFoundException` einmal mit `"wt"`, danach `flush` und, wo der Provider es zulässt, `fd.sync()`. `accessLost` ist wahr bei `SecurityException`, bei `FileNotFoundException` und wenn der dauerhafte Zugriff nicht mehr in `persistedUriPermissions` steht. Zeitlimit über `CancellationSignal` und einen eigenen Thread, denn `VaultStore` ruft in `NonCancellable` auf.
- [x] **Step 4:** Tests → PASS. Commit `feat: read and write the vault file through Android's file access`.
- [x] **Step 5:** `CloudProbeActivity` (nur Debug): Datei anlegen oder wählen, dann schreiben und sofort sowie nach 5 und 30 Sekunden zurücklesen; zeigt Dauer, Größe, SHA-256-Anfang und Art der Ausnahme. Inhalt: Zufallsbytes, kein Tresor.
- [ ] **Step 6:** Mit Koofr, Nextcloud, Google Drive und einem Ordner auf dem Gerät je diese Fälle prüfen und als Tabelle in `clearpass-versuch-cloud.md` festhalten:

| Fall | Gut ist |
| --- | --- |
| Datei anlegen, 100 KB schreiben, sofort zurücklesen | gleicher Inhalt |
| Kürzeren Inhalt schreiben | keine Reste des alten |
| Datei im Web oder am PC ändern, dann lesen | neuer Stand, spätestens beim zweiten Lesen |
| Geschriebene Datei im Web herunterladen | gleicher Inhalt |
| Flugmodus: lesen, schreiben, wieder online | klarer Fehler oder spätere Übertragung, kein stiller Verlust |
| Emulator neu starten, dann lesen | Zugriff besteht noch |
| Cloud-App beendet (`am force-stop`), dann lesen | geht oder klarer Fehler |

- [ ] **Step 7:** **Entscheidung.** Liefert ein Dienst sofort nach dem Schreiben noch den alten Stand, meldet `VaultStore` heute fälschlich `WRITE_NOT_CONFIRMED`: dann in `VaultStore.write` bis zu 3 Mal mit je 2 Sekunden Abstand nachlesen, mit Test `slowProviderIsConfirmedOnSecondRead`. Taugen weder Koofr noch Nextcloud, hier anhalten und Timo fragen. Die Liste der geprüften Dienste kommt in Task 9 in den Einrichtungstext. OneDrive wird nicht geprüft und nicht genannt.
- [ ] **Step 8:** Commit `test: probe cloud apps for safe saving`.

### Task 2: Tresorspeicher ergänzen

**Files:** Modify `store/VaultStore.kt`, `vault/VaultEdit.kt`; Test `store/VaultStoreTest.kt`; `FakeVaultFile` von dort nach `app/src/test/java/eu/clearpass/app/FakeVaultFile.kt` verschieben und um `accessLost` ergänzen

**Interfaces:** zusätzlich in `VaultStore`:

```kotlin
enum class FileMatch { SAME, OTHER_VAULT, UNREADABLE, UNREACHABLE }
class FileNotEmptyException : IOException()

val fileAccessLost: Boolean
/** For a new vault. Throws FileNotEmptyException and changes nothing if the file already has content. */
suspend fun create(vault: Vault): SaveResult
/** Whether [masterPassword] opens the last known state on the device. */
suspend fun checkPassword(masterPassword: String): Boolean
/** Saves with the old password first. Anything but Saved means that the old password still applies on this device. */
suspend fun changeMasterPassword(vault: Vault, newMasterPassword: String): SaveResult
/** Continues with [candidate] if it holds the same vault. [filePassword] only if it differs from the current one. */
suspend fun moveTo(candidate: VaultFile, filePassword: String? = null): FileMatch
/** Forgets everything that is readable. Waits for a running save. Afterwards [open] is needed again. */
suspend fun close()
```

- [x] **Step 1:** Tests schreiben:

```kotlin
@Test fun createWritesAndOpensAgain()
@Test fun createRefusesFileWithContent()               // FileNotEmptyException, content untouched, storage empty
@Test fun createOfflineSurvivesRestart()               // KeptOnDevice(UNREACHABLE), restarted().open() has the entry
@Test fun changedPasswordOpensNewAndNotOld()           // in the file; checkPassword accordingly
@Test fun passwordChangeMergesRemoteEditFirst()
@Test fun passwordChangeOfflineChangesNothing()        // UNREACHABLE, old password still opens file and device
@Test fun interruptedPasswordChangeLosesNothing()      // truncated write; and: write arrives but is not confirmed ->
                                                       // restart; old or new password, with saveWithNewPassword or recoverPending, has all entries
@Test fun movesToSameVaultAndMerges()                  // copy with an extra entry -> SAME, next save has both
@Test fun refusesOtherVault()                          // OTHER_VAULT, old file still in use, no entry mixed in
@Test fun moveWithOtherPasswordNeedsIt()               // UNREADABLE without, SAME with filePassword
@Test fun closeForgetsAndSaveIsRefused()               // save -> IllegalStateException until open()
@Test fun closeWaitsForRunningSave()
```

- [x] **Step 2:** → FAIL. **Step 3:** Umsetzen:
  - `create`: Datei lesen, nur bei 0 Bytes weiter; `pending` setzen, dann der normale Weg mit `leftEmpty = true`.
  - `changeMasterPassword`: erst `saveNow`; nur nach `Saved` Zugangsdaten und `masterKeyChanged` neu setzen, neue Schlüssel-Zufallswerte, dann schreiben. `pending` behält bis zur Bestätigung den Stand mit dem alten Passwort. Hat sich die Datei zwischen beiden Schritten geändert, von vorn, höchstens 3 Mal.
  - `moveTo`: `SAME`, wenn die Wurzelordner dieselbe UUID haben oder mindestens ein Eintrag dieselbe UUID hat.
- [x] **Step 4:** Alle `VaultStoreTest` → PASS. Commit `feat: create vaults, change the master password, move to another file`.

### Task 3: Einstellungen und Regeln fürs Entsperren

**Files:** Create `settings/AppSettings.kt`, `settings/DataStoreSettings.kt`, `session/UnlockPolicy.kt`; Modify Gradle-Dateien; Test `session/UnlockPolicyTest.kt`, `app/src/test/java/eu/clearpass/app/FakeSettings.kt`, `src/androidTest/…/settings/DataStoreSettingsTest.kt`

**Interfaces:**

```kotlin
data class VaultLocation(val uri: String, val name: String, val dir: String)   // dir: own folder below filesDir/vaults
class SealedPassword(val iv: ByteArray, val bytes: ByteArray)                   // encrypted with the Keystore key
data class AppSettings(
    val location: VaultLocation? = null,
    val lockAfterLeavingSeconds: Int = 60,          // 0, 60, 300, 900
    val lockOnScreenOff: Boolean = true,
    val lockAfterIdleSeconds: Int = 300,            // 60, 300, 900
    val clearClipboardSeconds: Int = 30,            // 15, 30, 60, 120
    val sealedPassword: SealedPassword? = null,     // null: fingerprint is off
    val lastPasswordUnlock: Instant? = null, val lastPasswordBoot: Int? = null,
    val fasterUnlockDeclined: Boolean = false,
    val backupFolder: String? = null,
)
interface SettingsStore { val data: Flow<AppSettings>; suspend fun update(change: (AppSettings) -> AppSettings) }

enum class PasswordReason { NOT_SET_UP, RESTARTED, TWO_WEEKS, CLOCK_CHANGED }
/** Null if the fingerprint is enough. */
fun passwordNeeded(settings: AppSettings, now: Instant, bootCount: Int): PasswordReason?
```

- [x] **Step 1:** Tests schreiben:

```kotlin
@Test fun fingerprintIsEnoughWithinTwoWeeks()    // 13 days 23 h -> null
@Test fun passwordAfterFourteenDays()            // exactly 14 days -> TWO_WEEKS
@Test fun passwordAfterRestart()                 // other bootCount -> RESTARTED
@Test fun clockSetBackNeedsPassword()            // now before lastPasswordUnlock -> CLOCK_CHANGED
@Test fun withoutSealedPassword()                // NOT_SET_UP
@Test fun settingsSurviveReopening()             // DataStore, all fields different from the default
@Test fun brokenSettingsFileFallsBackToDefaults() // no crash; the vault can be picked again
```

- [x] **Step 2:** → FAIL. **Step 3:** Umsetzen; Boot-Zähler aus `Settings.Global.BOOT_COUNT`. **Step 4:** → PASS. Commit `feat: settings and rules for the fingerprint`.

### Task 4: Session

**Files:** Create `session/SessionState.kt`, `session/VaultSession.kt`; Test `session/VaultSessionTest.kt`

**Interfaces:**

```kotlin
sealed interface SyncState {
    object InFile : SyncState
    object Saving : SyncState
    /** Opened from the copy on the device, nothing is waiting. */
    data class FromDevice(val accessLost: Boolean, val fileUnreadable: Boolean) : SyncState
    data class Waiting(val reason: KeepReason, val accessLost: Boolean) : SyncState
}
sealed interface SessionState {
    object Loading : SessionState
    object NoVault : SessionState
    data class Locked(val vaultName: String) : SessionState
    data class Open(val vault: Vault, val sync: SyncState, val notices: List<MergeNotice>,
        val needsOldPassword: Boolean, val draftWasSaved: Boolean) : SessionState
}
sealed interface UnlockResult {
    object Ok : UnlockResult
    data class Failed(val error: OpenError) : UnlockResult
    data class Unreachable(val accessLost: Boolean) : UnlockResult
}
/** [entryId] null: a new entry in [folderId]. [original] tells whether anything changed. */
data class EntryEditor(val entryId: UUID?, val folderId: UUID, val original: EntryDraft, val draft: EntryDraft)

class VaultSession(scope: CoroutineScope, private val settings: SettingsStore, private val clock: Clock, private val bootCount: Int,
    private val openStore: (VaultLocation) -> VaultStore) {
    val state: StateFlow<SessionState>
    val editor: StateFlow<EntryEditor?>
    suspend fun create(location: VaultLocation, masterPassword: String, rounds: Long): UnlockResult
    suspend fun connect(location: VaultLocation, masterPassword: String): UnlockResult   // stores the location only after success
    suspend fun unlock(masterPassword: String, byFingerprint: Boolean = false): UnlockResult
    fun edit(change: Vault.(now: Instant) -> Vault)      // visible at once, saved in the background
    fun startEditor(entryId: UUID?, folderId: UUID); fun changeDraft(draft: EntryDraft); fun saveEditor(); fun dropEditor()
    fun retrySave(); fun acceptUnknownLoss(); fun replaceUnreadableFile()
    suspend fun useFilePassword(password: String): Boolean
    suspend fun recoverPending(oldPassword: String): Boolean; suspend fun discardPending()
    suspend fun changeMasterPassword(current: String, new: String): SaveResult?          // null: current is wrong
    suspend fun moveTo(location: VaultLocation, filePassword: String? = null): FileMatch
    suspend fun disconnect()                             // forgets location, fingerprint and copies on the device; never touches the file
    fun noticesSeen()
    fun lock()
}
```

**Regeln:**

- **Speicherschleife:** Eine Coroutine speichert `state.vault`. Ist der Tresor danach noch derselbe wie beim Start, gilt `result.vault`. Wurde er inzwischen geändert, bleibt die geänderte Fassung sichtbar und wird sofort als Nächstes gespeichert; `VaultStore` führt sie über `Vault.state` zusammen.
- **Nach dem Entsperren** mit `needsSave` sofort speichern.
- **Unbekannte Daten:** Hat der Tresor `unknownElements` und fehlt die Zustimmung, ändern `edit` und `startEditor` nichts und setzen nur `Waiting(UNKNOWN_DATA)`. Darauf fragt die Oberfläche, also vor der ersten Änderung. Die Zustimmung gilt bis zum Sperren.
- **`needsOldPassword`:** Bis `recoverPending` oder `discardPending` sind Änderungen gesperrt.
- **`lock()`:** Zustand ist sofort `Locked`. Ein geänderter Entwurf wird vorher in den Tresor übernommen und gespeichert, danach `VaultStore.close()`. Ist der Entwurf eines neuen Eintrags ganz leer, wird er verworfen. `unlock` wartet auf das Ende davon.
- Eine Instanz von `VaultStore` je Ort, nie zwei gleichzeitig auf denselben Dateien.
- Nur ein Entsperren mit Hauptpasswort setzt `lastPasswordUnlock` und `lastPasswordBoot`.

- [x] **Step 1:** Tests schreiben, mit `FakeVaultFile`, `FakeSettings` und `runTest`:

```kotlin
@Test fun createConnectUnlockLock()                    // states in order; Locked holds no Vault
@Test fun failedConnectKeepsNothing()                  // wrong password -> location == null, no files in dir
@Test fun editIsVisibleBeforeSaved()                   // Saving, then InFile
@Test fun editDuringSaveKeepsBoth()                    // file.write suspended while the second edit happens -> both in the file
@Test fun offlineEditWaitsAndRetryDelivers()           // Waiting(UNREACHABLE) -> online, retrySave -> InFile
@Test fun lockSavesChangedDraft()                      // file has the draft, history has the old password, draftWasSaved after unlock
@Test fun lockOfflineKeepsDraft()                      // after unlock, still offline: entry has the draft
@Test fun lockDropsUntouchedAndEmptyDrafts()           // no write
@Test fun unlockRightAfterLockWaitsForSave()
@Test fun unknownDataAsksBeforeFirstEdit()             // nothing written, vault unchanged until acceptUnknownLoss
@Test fun fingerprintUnlockDoesNotExtendTwoWeeks()
@Test fun wrongCurrentPasswordChangesNothing()         // changeMasterPassword -> null
@Test fun passwordChangeRemovesSealedPassword()
@Test fun reselectedFileKeepsFingerprint()             // moveTo SAME -> sealedPassword unchanged, location new
@Test fun disconnectLeavesFileAlone()                  // file.content identical, dir gone, settings.location == null
```

- [x] **Step 2:** → FAIL. **Step 3:** Umsetzen. **Step 4:** → PASS. Commit `feat: keep the open vault and save in the background`.

### Task 5: Automatisch sperren

**Files:** Create `session/AutoLock.kt`, `ClearPassApp.kt`; Modify `AndroidManifest.xml`; Test `session/AutoLockTest.kt`

**Interfaces:**

```kotlin
/** [elapsed] counts on during deep sleep (SystemClock.elapsedRealtime). */
class AutoLock(private val scope: CoroutineScope, private val elapsed: () -> Long, private val settings: () -> AppSettings,
    private val isOpen: () -> Boolean, private val lock: () -> Unit) {
    fun onShown(); fun onHidden(); fun onTouched(); fun onScreenOff()
    /** Locks if a deadline has passed. Called before anything readable is shown. */
    fun check()
}
```

- [x] **Step 1:** Tests schreiben:

```kotlin
@Test fun locksOneMinuteAfterLeaving()            // 59 s open, 60 s locked
@Test fun comingBackInTimeKeepsItOpen()           // and the next leaving starts a full minute again
@Test fun locksOnReturnIfTimerNeverRan()          // clock jumps 10 min, no coroutine ran, onShown() -> locked before content
@Test fun screenOffLocksAtOnce()                  // and not with lockOnScreenOff = false
@Test fun fiveMinutesWithoutTouch()               // onTouched() starts over
@Test fun zeroSecondsLocksOnLeaving()
```

- [x] **Step 2:** → FAIL. **Step 3:** Umsetzen. `ClearPassApp` baut Einstellungen, Session und `AutoLock`, zählt gestartete Activities (`ActivityLifecycleCallbacks`; ein Drehen zählt nicht als Verlassen) und empfängt `ACTION_SCREEN_OFF` zur Laufzeit. `onShown` läuft in `onActivityPreStarted` beziehungsweise vor Android 10 am Anfang von `onStart`.
- [x] **Step 4:** → PASS. Commit `feat: lock automatically`.

**Bekannte Grenze:** Friert Android die App ein, bleibt der Tresor bis zum nächsten Aufwachen im Arbeitsspeicher, ist aber nicht erreichbar. Zeichenketten lassen sich in Java nicht zuverlässig überschreiben. Beides in ADR 0004 festhalten (Task 12).

### Task 6: Zwischenablage

**Files:** Create `clipboard/SecretClipboard.kt`, `clipboard/ClipboardClearService.kt`; Modify `AndroidManifest.xml`; Test `src/androidTest/…/clipboard/SecretClipboardTest.kt`

**Interfaces:** `class SecretClipboard(context: Context) { fun copy(text: String, sensitive: Boolean, clearAfterSeconds: Int); fun clear() }`

Ein Zeitgeber allein reicht nicht, weil Android die App nach dem Verlassen einfriert. Deshalb hält ein kurzer Vordergrunddienst (`foregroundServiceType="shortService"`, Berechtigung `FOREGROUND_SERVICE`) die App bis zum Leeren wach. Er zeigt „Zwischenablage wird gleich geleert“ mit dem Knopf „Jetzt leeren“. Die Berechtigung für Benachrichtigungen fragt clearpass nicht ab, der Dienst läuft auch ohne.

- [x] **Step 1:** Tests schreiben:

```kotlin
@Test fun marksSecretsAsSensitive()        // ClipDescription.EXTRA_IS_SENSITIVE == true (key as text below API 33)
@Test fun clearsAfterTheSetTime()          // 2 s
@Test fun secondCopyStartsTheTimeAgain()
@Test fun userNameIsClearedToo()           // sensitive == false, same timer
```

- [x] **Step 2:** → FAIL. **Step 3:** Umsetzen: `clearPrimaryClip()` ab API 28, davor leerer Text. Sperren leert nicht vorzeitig, sonst ließe sich nach dem Wechsel in eine andere App nichts einfügen.
- [ ] **Step 4:** → PASS. Von Hand: kopieren, Startbildschirm, `adb -s emulator-5582 shell am freeze eu.clearpass.app.debug` darf das Leeren nach 30 Sekunden nicht verhindern; schlägt der Befehl wegen des Dienstes fehl, ist das ebenfalls in Ordnung. Commit `feat: copy and clear the clipboard`.

**Folge:** Hat der Nutzer in den 30 Sekunden in einer anderen App etwas Neues kopiert, wird auch das geleert. Im Hintergrund darf clearpass die Zwischenablage nicht lesen und kann es nicht unterscheiden.

### Task 7: Fingerabdruck

**Files:** Create `security/FingerprintKey.kt`; Test `src/androidTest/…/security/FingerprintKeyTest.kt`

**Interfaces:**

```kotlin
class FingerprintKey(context: Context) {
    val available: Boolean                                   // BiometricManager.canAuthenticate(BIOMETRIC_STRONG) == SUCCESS
    /** Null if the user cancelled. */
    suspend fun seal(activity: FragmentActivity, masterPassword: String): SealedPassword?
    suspend fun open(activity: FragmentActivity, sealed: SealedPassword): FingerprintResult
    fun forget()
}
sealed interface FingerprintResult {
    class Password(val value: String) : FingerprintResult
    object Cancelled : FingerprintResult
    object LockedOut : FingerprintResult                     // too many attempts
    object Invalidated : FingerprintResult                   // new finger enrolled or key gone: use the master password
}
```

- [x] **Step 1:** Test: Schlüsseleigenschaften über `KeyInfo` prüfen (`isUserAuthenticationRequired`, `isInvalidatedByBiometricEnrollment`, nur Biometrie, keine Gültigkeitsdauer) und dass Verschlüsseln ohne Bestätigung `UserNotAuthenticatedException` wirft. Hat der Emulator keinen Finger angelernt, `assumeTrue` überspringen und das melden.
- [x] **Step 2:** → FAIL. **Step 3:** Umsetzen: AES-256-GCM im `AndroidKeyStore`, je Bestätigung ein `CryptoObject`. StrongBox versuchen, sonst ohne. `KeyPermanentlyInvalidatedException` und `UnrecoverableKeyException` → `Invalidated`, dazu Schlüssel löschen. Bei jedem neuen `seal` einen neuen Schlüssel erzeugen.
- [ ] **Step 4:** → PASS. Commit `feat: unlock with a fingerprint`. Das Anlernen eines Fingers im Emulator braucht eine Displaysperre: vorher Timo fragen, denn dort ist sein Konto angemeldet; danach zurückstellen.

### Task 8: Fenster, Wege und Bausteine

**Files:** Create `ui/Navigator.kt`, `ui/components/` (`ClearScreen.kt`, `ClearButton.kt`, `PasswordField.kt`, `ConfirmDialog.kt`, `Banner.kt`), beide `ScreenProtection.kt`; Modify `MainActivity.kt`, `themes.xml`, `values-night/colors.xml` (neu, `page` `#00070D`); Test `ui/NavigatorTest.kt`, `src/androidTest/…/ui/WindowTest.kt`

**Interfaces:**

```kotlin
sealed interface Screen {
    data class Folder(val id: UUID?) : Screen          // null: root
    data class Entry(val id: UUID) : Screen
    data class History(val entryId: UUID) : Screen
    object EditEntry : Screen; object RecycleBin : Screen; object Generator : Screen; object Settings : Screen
    object ChangePassword : Screen; object Backups : Screen; object Licenses : Screen
}
class Navigator { val current: Screen; fun open(screen: Screen); fun back(): Boolean; fun keepOnly(exists: (Screen) -> Boolean); fun reset() }
fun Activity.protectScreen()                            // debug and release variant
@Composable fun PasswordField(state: TextFieldState, label: String, onDone: () -> Unit, error: String? = null)
```

- [x] **Step 1:** Tests schreiben:

```kotlin
@Test fun backReturnsToFolderAndEndsAtRoot()
@Test fun vanishedEntryIsLeft()                 // keepOnly after a merge removed the entry -> its folder is shown
@Test fun windowIsSecure()                      // FLAG_SECURE set in onCreate, before setContent
@Test fun lockedShowsNoVaultContent()           // after lock() no node with the entry title exists
@Test fun rotationKeepsScreenAndDraft()
```

- [x] **Step 2:** → FAIL. **Step 3:** Umsetzen. `MainActivity` wird `FragmentActivity` (nötig für `BiometricPrompt`), meldet `onUserInteraction` an `AutoLock` und zeigt je `SessionState` Einrichtung, Entsperren oder Tresor. Nach dem Entsperren ist man wieder dort, wo man war; nur der Bearbeiten-Bildschirm ist zu. Die Debug-Fassung von `protectScreen` lässt `FLAG_SECURE` weg, wenn die App mit `--ez screenshots true` gestartet wurde. Die Release-Fassung liest diesen Wert nicht.
- [x] **Step 4:** → PASS. Commit `feat: app window and navigation`.

### Task 9: Einrichten und Entsperren

**Files:** Create `ui/setup/SetupScreen.kt`, `ui/setup/CreateVaultScreen.kt`, `ui/setup/OpenVaultScreen.kt`, `ui/unlock/UnlockScreen.kt`; Modify beide `strings.xml`; Test `src/androidTest/…/ui/SetupTest.kt`, `UnlockTest.kt`

**Ablauf:**

- **Anlegen:** Speicherort wählen (`ACTION_CREATE_DOCUMENT`, `application/octet-stream`, Vorschlag `clearpass.kdbx`), Hauptpasswort zweimal, Haken bei „Ich habe verstanden“, währenddessen misst `KdfTuning.measure()` die Rundenzahl. Der Hinweis steht über den Feldern:
  - EN: „Nobody can recover your master password. If you forget it, everything in the vault is lost.“
  - DE: „Niemand kann dein Hauptpasswort wiederherstellen. Vergisst du es, ist alles im Tresor verloren.“
- **Öffnen:** Datei wählen (`ACTION_OPEN_DOCUMENT`, `*/*`), Hauptpasswort. Erlaubt der Dienst nur Lesen: Meldung und andere Datei wählen.
- **Entsperren:** Passwortfeld, Knopf mit Fortschritt, Fingerabdruck startet von selbst, wenn `passwordNeeded` null liefert. Sonst steht der Grund da („Nach einem Neustart“, „Alle zwei Wochen, damit du es nicht vergisst“).
- Haken „Nächstes Mal mit Fingerabdruck“ beim Anlegen, Öffnen und Entsperren, wenn verfügbar und noch nicht eingerichtet. Danach folgt direkt `FingerprintKey.seal`. So muss das Hauptpasswort nirgends zwischengelagert werden.

**Fehlertexte (DE; EN entsprechend):**

| Fall | Text |
| --- | --- |
| `WrongPasswordOrDamaged` | „Der Tresor lässt sich nicht öffnen. Meist ist das Hauptpasswort falsch. Es kann auch sein, dass die Datei beschädigt ist oder eine Schlüsseldatei verlangt, die clearpass noch nicht unterstützt.“ |
| `NotAVault` | „Das ist keine KeePass-Datei (.kdbx).“ |
| `UnsupportedVersion` | „Dieses alte KeePass-Format kann clearpass nicht lesen. Speichere den Tresor in KeePassXC als KDBX 4.“ |
| `UnsupportedContent` | „Dieser Tresor enthält Anhänge in einer Form, die clearpass falsch lesen würde. Speichere ihn in KeePassXC einmal als KDBX 4.“ |
| `Unreachable` | „Die Datei ist gerade nicht erreichbar. Prüfe die Verbindung und die App deines Cloud-Anbieters.“ |
| Fingerabdruck ungültig | „Auf dem Gerät hat sich ein Fingerabdruck geändert. Gib zur Sicherheit dein Hauptpasswort ein.“ |

- [x] **Step 1:** Tests schreiben:

```kotlin
@Test fun createNeedsMatchingPasswordsAndConsent()     // button disabled until both; empty password never allowed
@Test fun shortPasswordWarnsButWorks()                 // 11 characters: hint; 12: none
@Test fun wrongPasswordShowsReasonAndKeepsScreen()     // text above, field emptied, focus in the field
@Test fun doubleTapUnlocksOnce()
@Test fun cancelledFilePickerChangesNothing()
@Test fun reasonForPasswordIsShown()                   // RESTARTED, TWO_WEEKS
```

- [x] **Step 2:** → FAIL. **Step 3:** Umsetzen. **Step 4:** → PASS. Commit `feat: create, open and unlock a vault`.

### Task 10: Tresor, Eintrag, Generator

**Files:** Create `ui/vault/FolderScreen.kt`, `ui/vault/FolderDialogs.kt`, `ui/vault/RecycleBinScreen.kt`, `ui/entry/EntryScreen.kt`, `ui/entry/EditEntryScreen.kt`, `ui/entry/HistoryScreen.kt`, `ui/generator/GeneratorScreen.kt`, `ui/generator/WordLists.kt`; Test `ui/vault/FolderListTest.kt`, `src/androidTest/…/ui/VaultTest.kt`, `EntryTest.kt`, `GeneratorTest.kt`

**Interfaces:** `data class FolderList(val folders: List<Group>, val entries: List<Entry>)`, `fun Vault.listFolder(id: UUID?, locale: Locale): FolderList` (ohne Papierkorb, nach Titel mit `Collator`), `object WordLists { fun load(context: Context, language: String): List<String> }`

**Bildschirme:**

- **Ordner:** oben Suche über den ganzen Tresor, darunter Ordner, dann Einträge mit Titel und Benutzername. Bei Treffern steht der Ordner dabei. Knopf „+“ für Eintrag oder Ordner. Menü: Generator, Papierkorb, Einstellungen, Sperren. Ordner umbenennen, verschieben, in den Papierkorb. Leerer Tresor und keine Treffer haben je einen eigenen Text. Einträge ohne Titel heißen „Ohne Titel“.
- **Eintrag:** Benutzername, Passwort (verdeckt, Auge zeigt es, Zeichen in Festbreite), Adresse, Notizen, geändert am. Kopieren je Feld. Adresse öffnet nur `http` und `https`; fehlt das Schema, gilt `https`. Zeile zu weiteren Feldern und Anhängen, falls vorhanden. Bearbeiten, Verschieben, Verlauf, Papierkorb mit „Rückgängig“.
- **Bearbeiten:** fünf Felder, am Passwort ein Knopf zum Generator, der das Ergebnis übernimmt. Zurück mit Änderungen fragt „Verwerfen?“.
- **Verlauf:** Fassungen mit Datum, neueste zuerst; ansehen und zurückholen.
- **Papierkorb:** zurückholen, endgültig löschen, leeren; die letzten beiden mit Rückfrage, die sagt, dass es nicht rückgängig geht.
- **Generator:** Umschalter Passwort oder Wortfolge; Länge 8 bis 128, Zeichenarten, ähnliche Zeichen weglassen; 4 bis 12 Wörter, Trennzeichen, Großschreibung, Liste Englisch oder Deutsch (Vorgabe nach App-Sprache). Die letzte gewählte Zeichenart lässt sich nicht abschalten.

- [x] **Step 1:** Tests schreiben:

```kotlin
@Test fun sortsByLanguageRulesAndHidesBin()        // de: "Äpfel" between "Apfel" and "Birne"
@Test fun searchFindsAcrossFolders()               // hit shows its folder; password text is not found
@Test fun addEditAndSeeHistory()                   // old password in the history, restore brings it back
@Test fun passwordIsHiddenUntilShown()             // also for the accessibility tree
@Test fun recycleUndoRestore()
@Test fun emptyingBinAsksFirst()
@Test fun leavingChangedEditorAsks()               // unchanged: leaves at once
@Test fun generatedPasswordLandsInEditor()
@Test fun hiddenFieldsAreMentioned()               // keepassxc.kdbx: otp entry
@Test fun onlyWebAddressesOpen()                   // "javascript:", "intent:", "file:" have no open button
@Test fun thousandEntriesScroll()                  // LazyColumn, search result within 1 s
```

- [x] **Step 2:** → FAIL. **Step 3:** Umsetzen. Suche und Listen außerhalb des Hauptthreads rechnen. **Step 4:** → PASS. Commits je Bereich: `feat: browse and search the vault`, `feat: view and edit entries`, `feat: password generator screen`.

### Task 11: Hinweise zum Abgleich

**Files:** Create `ui/sync/SyncBanner.kt`, `ui/sync/SyncDialogs.kt`, `ui/sync/FasterUnlockDialog.kt`; Modify `vault/KdfTuning.kt`; Test `vault/KdfTuningTest.kt`, `src/androidTest/…/ui/SyncTest.kt`

**Interfaces:** `fun Vault.measureUnlock(): Long` in `KdfTuning.kt`: nur die Schlüsselberechnung, ohne Dateizugriff (`measureKeyTransformMillis`)

| Zustand | Anzeige und Knöpfe |
| --- | --- |
| `Saving` | dünner Fortschritt, kein Text |
| `Waiting(UNREACHABLE)` | „Änderungen sind auf dem Gerät gesichert, aber noch nicht in der Datei.“ · Erneut versuchen · Datei neu auswählen |
| `accessLost` | „clearpass darf nicht mehr auf die Datei zugreifen.“ · Datei neu auswählen |
| `FromDevice` | „Letzter Stand vom Gerät. Neuere Änderungen vom PC fehlen vielleicht.“ · dieselben Knöpfe |
| `fileUnreadable`, `REMOTE_PASSWORD_CHANGED` | „Die Datei lässt sich mit deinem Hauptpasswort nicht öffnen. Wurde es am PC geändert?“ · Neues Passwort eingeben · Datei ersetzen (Rückfrage: Änderungen vom PC gehen verloren, eine Sicherungskopie bleibt) |
| `REMOTE_DAMAGED` | „Die Datei ist leer oder beschädigt.“ · Datei ersetzen · Datei neu auswählen |
| `WRITE_NOT_CONFIRMED`, `STILL_CHANGING` | wie `UNREACHABLE` |
| `MERGE_FAILED` | „Die beiden Fassungen ließen sich nicht zusammenführen. Deine liegt als Sicherungskopie auf dem Gerät.“ · Sicherungskopien |
| `UNKNOWN_DATA` | „Dieser Tresor enthält Daten, die clearpass nicht kennt und beim Speichern löschen würde:“ Liste der Namen · Trotzdem speichern · Nichts ändern |
| `needsOldPassword` | „Auf dem Gerät warten Änderungen, die noch mit dem alten Hauptpasswort gesichert sind.“ · Altes Passwort eingeben · Verwerfen |
| `notices` | Liste nach Art mit Titeln, Tippen öffnet den Eintrag |
| `draftWasSaved` | „Beim Sperren war ein Eintrag offen. Deine Eingaben wurden gespeichert.“ |

**Datei neu auswählen:** `OTHER_VAULT` → „Das ist ein anderer Tresor. clearpass hat nichts geändert.“ `UNREADABLE` → nach dem Passwort der Datei fragen.

**Schneller entsperren:** einmal nach dem Entsperren, wenn `isSlow`. Text nennt gemessene und erwartete Sekunden und sagt: „Ein schwaches Hauptpasswort ist dann weniger geschützt.“ Ablehnen setzt `fasterUnlockDeclined`. Nach Zustimmung `withFasterUnlock(roundsFor(measure(), MIN_ROUNDS))` speichern.

- [x] **Step 1:** Tests schreiben:

```kotlin
@Test fun everyKeepReasonHasTextAndButton()          // loops over KeepReason.entries
@Test fun retryClearsBanner()
@Test fun replacingFileAsksFirst()
@Test fun otherVaultIsRefusedWithMessage()
@Test fun unknownDataDialogBeforeEditor()            // unknown-xml.kdbx: names listed, "Nichts ändern" writes nothing
@Test fun slowVaultIsOfferedOnce()                   // declined -> not again after the next unlock
@Test fun returningToAppRetriesWaitingSave()
```

- [x] **Step 2:** → FAIL. **Step 3:** Umsetzen. **Step 4:** → PASS. Commit `feat: tell the user about the state of the file`.

### Task 12: Einstellungen, Sicherungen, Lizenzen

**Files:** Create `ui/settings/SettingsScreen.kt`, `ChangePasswordScreen.kt`, `BackupsScreen.kt`, `LicensesScreen.kt`, `store/BackupFolder.kt`, `res/raw/licenses.txt`, `docs/adr/0004-what-locking-protects.md`; Modify `docs/third-party.md`; Test `src/androidTest/…/store/BackupFolderTest.kt`, `…/ui/SettingsTest.kt`

**Interfaces:**

```kotlin
class BackupFolder(private val resolver: ContentResolver, private val treeUri: Uri, private val max: Int = 10) {
    /** Copies what is missing, keeps the newest [max]. Touches only files named clearpass-backup-<time>.kdbx. */
    suspend fun mirror(copies: List<BackupCopy>)        // throws IOException
}
```

- **Einstellungen:** Werte aus Task 3; Fingerabdruck an und aus (an fragt das Hauptpasswort); Hauptpasswort ändern; Tresordatei (Name, neu auswählen, anderen Tresor öffnen); Sicherungen; Version; Lizenzen.
- **Hauptpasswort ändern:** Nach Erfolg sagen, dass ältere Sicherungskopien weiter mit dem alten Passwort aufgehen, und den Fingerabdruck neu anbieten. Ohne Bestätigung: „Es ließ sich nicht sicher feststellen, ob die Datei schon das neue Hauptpasswort hat. Falls das neue nicht passt, nimm das alte.“
- **Anderen Tresor öffnen:** Rückfrage nennt, was auf dem Gerät gelöscht wird (Sicherungskopien, wartende Änderungen, Fingerabdruck). Warten Änderungen, muss man das eigens bestätigen.
- **Sicherungen:** Liste mit Zeitpunkt, „Kopie speichern unter …“, Ordner wählen. Hinweis: „Ohne eigenen Ordner sind die Kopien weg, wenn du clearpass deinstallierst.“ Ein Fehler im Ordner verhindert nie das Speichern des Tresors, er steht nur hier.
- **Lizenzen:** Alles aus `docs/third-party.md` mit vollem Lizenztext. Vorher ergänzen: die aus Bouncy Castle übernommenen Dateien in kotpass, DataStore, Biometric, Material Symbols. Lizenztexte an der Quelle nachlesen, nicht aus dem Gedächtnis.

- [x] **Step 1:** Tests schreiben:

```kotlin
@Test fun mirrorKeepsTenAndForeignFiles()        // 12 copies, plus "urlaub.kdbx" -> 10 copies and "urlaub.kdbx"
@Test fun mirrorTwiceAddsNothing()
@Test fun lostFolderDoesNotBlockSaving()         // state becomes InFile, settings show the error
@Test fun changedLockTimeAppliesAtOnce()
@Test fun passwordChangeNeedsCurrentPassword()
@Test fun disconnectWarnsAboutWaitingChanges()
@Test fun licensesNameEveryThirdParty()          // kotpass, Bouncy Castle, Okio, EFF, dys2p, AndroidX
```

- [x] **Step 2:** → FAIL. **Step 3:** Umsetzen. ADR 0004: was Sperren schützt und was nicht, der Weg des Hauptpassworts beim Fingerabdruck, Grenzen im Arbeitsspeicher, Entwurf beim Sperren. **Step 4:** → PASS. Commit `feat: settings, backups and licenses`.

### Task 13: Gesamtprüfung

**Files:** Modify `README.md`, `GLOSSARY.md` (falls neue Begriffe), dieser Plan, der [Überblick](2026-12-23-mvp-ueberblick.md); im Projektordner `clearpass-funktionen.md`, `clearpass-entscheidungen.md`, `clearpass.md`; `start_placeholder` aus den Texten löschen

- [ ] **Step 1:** `gradlew testDebugUnitTest lintDebug` → 0 Fehler, auch mit gesetztem `KEEPASSXC_CLI`, damit die Gegenprobe nicht übersprungen wird. Alle Gerätetests auf `emulator-5582` → PASS.
- [x] **Step 2:** Release bauen und mit Test-Tresor starten, weil R8 kotpass, Biometrie oder DataStore beschädigen kann. Unter dem Paketnamen `eu.clearpass.app` nur installieren, solange es keine Play-Store-Version gibt, danach wieder entfernen. `aapt2 dump permissions`: kein `INTERNET`; erwartet sind nur `FOREGROUND_SERVICE`, `USE_BIOMETRIC`, `USE_FINGERPRINT` und die eigene Berechtigung von AndroidX für nicht exportierte Empfänger.
- [ ] **Step 3:** Ablauf im Emulator, je einmal mit Koofr und Nextcloud: anlegen → 3 Einträge → am PC in KeePassXC einen ändern und einen anlegen → am Handy denselben ändern → speichern → Hinweis erscheint → KeePassXC zeigt alle Fassungen.
- [x] **Step 4:** Mit `--ez screenshots true` alle Bildschirme in Hell und Dunkel, Deutsch und Englisch ansehen, dazu Schriftgröße 200 % und von rechts nach links (Entwickleroption). Danach Systemeinstellungen zurückstellen. Ohne den Schalter: Bildschirmfoto wird abgelehnt, App-Übersicht zeigt nichts.
- [ ] **Step 5:** Mit TalkBack einmal anlegen, Eintrag erfassen, kopieren. Ein verdecktes Passwort wird nicht vorgelesen.
- [x] **Step 6:** `adb -s emulator-5582 logcat -d` nach Test-Passwörtern und Titeln durchsuchen → keine Treffer. In den App-Dateien (`run-as eu.clearpass.app.debug`) ebenso.
- [x] **Step 7:** Unterlagen nachführen, Festlegungen aus diesem Plan nach `clearpass-entscheidungen.md`. Commit `docs: record the app`.
- [ ] **Step 8:** Timo testet auf dem Handy mit einem Test-Tresor. Das Handy misst dabei auch, wie lange ein Tresor aus KeePassXC wirklich braucht; bisher ist das nur geschätzt.

**Stand 24.12.2026:** Offen sind Task 1 Step 6 bis 8 (Koofr, Nextcloud, Google Drive), Task 6 Step 4 (Einfrieren von Hand), Task 7 Step 4 (Finger im Emulator) und hier Step 1 (nur die Gegenprobe mit KeePassXC fehlt), Step 3, 5 und 8. Die Bilder für Step 4 entstanden in einem Testlauf, der Sprache, Schriftgröße und Richtung nur in der App umstellt.

---

**Reihenfolge:** Task 1 Step 5 bis 7 braucht die Testkonten und muss vor Task 9 fertig sein. Task 5, 6 und 7 hängen nicht voneinander ab.

**Fertig ist Teil 2,** wenn alle Tests grün sind, der Ablauf aus Task 13 Step 3 mit mindestens einem Cloud-Dienst ohne Verlust klappt und Timo die App mit einem Test-Tresor benutzt hat.
