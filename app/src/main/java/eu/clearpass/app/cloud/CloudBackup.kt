package eu.clearpass.app.cloud

import java.io.IOException
import java.net.URI
import java.net.URISyntaxException
import java.net.URLDecoder
import java.security.MessageDigest
import java.time.Clock
import java.time.Instant
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** What the user has to be told. */
enum class CloudMessage { CONNECTED, NOT_CONNECTED, SAVED, NOT_SAVED, NO_BACKUPS, NOT_READ, NO_PLAY_SERVICES }

/** The encrypted vault file as it was last confirmed. [id] stands for this vault on this installation, see [vaultId]. */
class CurrentVault(val id: String, val bytes: ByteArray)

/** A backup at a service. */
data class SavedBackup(val file: CloudFile, val savedAt: Instant, val vaultId: String)

enum class SaveResult { SAVED, UNCHANGED, SIGN_IN_AGAIN, FULL, FAILED }

/**
 * Keeps the last [KEPT] states of the vault at every service the user has connected.
 * It only ever sees the encrypted file and works while the vault is locked.
 */
class CloudBackup(
    val config: CloudConfig,
    private val store: LinkStore,
    private val oauth: OAuth,
    private val google: GoogleAccess,
    private val transport: Transport,
    private val vault: suspend () -> CurrentVault?,
    private val clock: Clock,
    /** Has a backup made soon, once there is a network. */
    private val schedule: () -> Unit,
    private val cancelScheduled: () -> Unit,
) {
    private val saving = Mutex()
    private val messages = MutableStateFlow<CloudMessage?>(null)

    val links: StateFlow<List<CloudLink>> = store.links
    val message: StateFlow<CloudMessage?> = messages.asStateFlow()

    fun tell(message: CloudMessage) {
        messages.value = message
    }

    fun messageShown() {
        messages.value = null
    }

    /** The vault file may have a new state. */
    fun changed() {
        if (links.value.any { it.problem != CloudProblem.SIGN_IN_AGAIN }) schedule()
    }

    /** The page to sign in on. The answer comes to [finishSignIn]. */
    suspend fun signInPage(service: CloudService): String = withContext(Dispatchers.IO) {
        oauth.begin(service).also(store::begin).let(oauth::pageFor)
    }

    /** Takes the address the browser came back with. */
    suspend fun finishSignIn(answer: String) = withContext(Dispatchers.IO) {
        val address = try {
            URI(answer)
        } catch (_: URISyntaxException) {
            return@withContext
        }
        val fields = fieldsOf(address.rawQuery.orEmpty())
        connect {
            // Anyone can open such an address, so an answer nobody waits for is not worth a word.
            val signIn = fields["state"]?.let(store::takeSignIn) ?: return@withContext
            val code = fields["code"]
            if (code.isNullOrBlank() || !oauth.isFresh(signIn) || address.path != URI(oauth.redirect(signIn.service)).path) throw CloudException("Refused")
            val tokens = oauth.exchange(signIn, code)
            CloudLink(signIn.service, accessToken = tokens.access, refreshToken = tokens.refresh.orEmpty(), expiresAt = tokens.expiresAt)
        }
    }

    /** [token] is what Play services gave after the user agreed. */
    suspend fun finishGoogle(token: String) = withContext(Dispatchers.IO) {
        connect {
            val account = google.accountOf(token, transport)
            // Several accounts may be on the phone, so it has to work for this one without a question.
            google.forAccount(account).token(null)
            CloudLink(CloudService.GOOGLE_DRIVE, account = account)
        }
    }

    private suspend inline fun connect(newLink: () -> CloudLink) {
        try {
            store.connect(newLink())
        } catch (_: IOException) {
            return tell(CloudMessage.NOT_CONNECTED)
        }
        tell(CloudMessage.CONNECTED)
        schedule()
    }

    /** Forgets the sign-in. The backups there stay. */
    suspend fun disconnect(service: CloudService) = withContext(Dispatchers.IO) {
        store.disconnect(service)
        if (links.value.isEmpty()) cancelScheduled()
    }

    /** Saves to every connected service that does not have the current state yet, or to [only] in any case. */
    suspend fun save(only: CloudService? = null): Map<CloudService, SaveResult> = saving.withLock {
        val current = vault() ?: return emptyMap()
        val hash = sha256(current.bytes)
        links.value.filter { only == null || it.service == only }.associate { link ->
            val done = only == null && hash == link.savedHash && link.problem == null
            link.service to if (done) SaveResult.UNCHANGED else saveTo(link, current, hash)
        }
    }

    private suspend fun saveTo(link: CloudLink, current: CurrentVault, hash: String): SaveResult = withContext(Dispatchers.IO) {
        fun failed(problem: CloudProblem, result: SaveResult): SaveResult {
            try {
                store.update(link.id) { it.copy(problem = problem) }
            } catch (_: IOException) {
                // The device is full, too. The result still tells.
            }
            return result
        }
        try {
            val files = filesOf(link)
            val now = clock.instant()
            files.write(backupName(now, current.id), current.bytes)
            store.update(link.id) { it.copy(savedAt = now.toEpochMilli(), savedHash = hash, problem = null) }
            tidyUp(files, current.id)
            SaveResult.SAVED
        } catch (_: SignInNeededException) {
            failed(CloudProblem.SIGN_IN_AGAIN, SaveResult.SIGN_IN_AGAIN)
        } catch (_: StorageFullException) {
            failed(CloudProblem.STORAGE_FULL, SaveResult.FULL)
        } catch (_: IOException) {
            failed(CloudProblem.NO_ANSWER, SaveResult.FAILED)
        }
    }

    /** Only backups of this vault on this installation. When it fails, the next backup does it. */
    private suspend fun tidyUp(files: CloudFiles, vaultId: String) = try {
        backupsIn(files.list()).filter { it.vaultId == vaultId }.drop(KEPT).forEach { files.delete(it.file) }
    } catch (_: IOException) {
        // The backup itself is safe.
    }

    /** Newest first; null when the service does not answer. */
    suspend fun backups(service: CloudService): List<SavedBackup>? = asking(service) { backupsIn(it.list()) }

    /** Null when the service does not answer. */
    suspend fun read(service: CloudService, backup: SavedBackup): ByteArray? = asking(service) { it.read(backup.file) }

    private suspend fun <T> asking(service: CloudService, question: suspend (CloudFiles) -> T): T? = withContext(Dispatchers.IO) {
        val link = links.value.firstOrNull { it.service == service } ?: return@withContext null
        try {
            question(filesOf(link))
        } catch (e: IOException) {
            if (e is SignInNeededException) try {
                store.update(link.id) { it.copy(problem = CloudProblem.SIGN_IN_AGAIN) }
            } catch (_: IOException) {
                // Only the hint is missing then.
            }
            null
        }
    }

    private fun filesOf(link: CloudLink): CloudFiles {
        val access = if (link.service == CloudService.GOOGLE_DRIVE) google.forAccount(link.account.orEmpty()) else OAuthAccess(link, store, oauth, clock::millis)
        return cloudFiles(link.service, access, transport)
    }

    companion object {
        const val KEPT = 10
    }
}

private fun fieldsOf(query: String): Map<String, String> = query.split('&').filter { '=' in it }.associate {
    val value = it.substringAfter('=')
    it.substringBefore('=') to try {
        URLDecoder.decode(value, "UTF-8")
    } catch (_: IllegalArgumentException) {
        ""
    }
}

private val BACKUP_NAME = Regex("""clearpass-backup-(\d{4}-\d\d-\d\d)T(\d\d)-(\d\d)-(\d\d)Z-([0-9a-f]{8})\.kdbx""")

/** From the folder that each vault gets on each installation, so a second device never deletes the backups of the first. */
internal fun vaultId(dir: String): String = sha256(dir.toByteArray()).take(8)

internal fun backupName(at: Instant, vaultId: String) = "clearpass-backup-${at.truncatedTo(ChronoUnit.SECONDS).toString().replace(':', '-')}-$vaultId.kdbx"

/** Newest first; files of another kind are left out, so they are never deleted either. */
internal fun backupsIn(files: List<CloudFile>): List<SavedBackup> = files.mapNotNull { file ->
    val (day, hour, minute, second, id) = BACKUP_NAME.matchEntire(file.name)?.destructured ?: return@mapNotNull null
    try {
        SavedBackup(file, Instant.parse("${day}T$hour:$minute:${second}Z"), id)
    } catch (_: DateTimeParseException) {
        null
    }
}.sortedWith(compareByDescending<SavedBackup> { it.savedAt }.thenBy { it.file.name })

private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).hex()
