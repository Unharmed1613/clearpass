package eu.clearpass.app.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.core.app.ActivityOptionsCompat
import androidx.test.platform.app.InstrumentationRegistry
import eu.clearpass.app.FakeSettings
import eu.clearpass.app.FakeVaultFile
import eu.clearpass.app.TestVaults
import eu.clearpass.app.autofill.AutofillSetup
import eu.clearpass.app.autofill.ChromeState
import eu.clearpass.app.backup.VaultCopy
import eu.clearpass.app.cloud.CloudBackup
import eu.clearpass.app.cloud.CloudConfig
import eu.clearpass.app.cloud.CloudService
import eu.clearpass.app.cloud.CurrentVault
import eu.clearpass.app.cloud.FakeDropbox
import eu.clearpass.app.cloud.FakeGoogle
import eu.clearpass.app.cloud.FakeSealer
import eu.clearpass.app.cloud.LinkStore
import eu.clearpass.app.cloud.OAuth
import eu.clearpass.app.security.Fingerprint
import eu.clearpass.app.security.FingerprintResult
import eu.clearpass.app.session.BackupMirror
import eu.clearpass.app.session.SessionState
import eu.clearpass.app.session.SyncState
import eu.clearpass.app.session.UnlockResult
import eu.clearpass.app.session.VaultPlaces
import eu.clearpass.app.session.VaultSession
import eu.clearpass.app.settings.SealedPassword
import eu.clearpass.app.settings.VaultLocation
import eu.clearpass.app.store.BackupCopy
import eu.clearpass.app.store.VaultStorage
import eu.clearpass.app.store.VaultStore
import eu.clearpass.app.ui.theme.ClearPassTheme
import eu.clearpass.app.vault.Vault
import eu.clearpass.app.vault.VaultCodec
import java.io.File
import java.io.IOException
import java.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class FakeFingerprint : Fingerprint {
    override var available = false
    var next: FingerprintResult = FingerprintResult.Cancelled
    var sealed: String? = null
    var opened = 0

    override suspend fun seal(activity: Activity, masterPassword: String): SealedPassword {
        sealed = masterPassword
        return SealedPassword(byteArrayOf(1), byteArrayOf(2))
    }

    override suspend fun open(activity: Activity, sealed: SealedPassword): FingerprintResult = next.also { opened++ }
    override fun forget() { sealed = null }
}

class FakeAutofillSetup : AutofillSetup {
    override val supported = true
    override var active = false
    override var chrome = ChromeState.OFF
    override fun appName(packageName: String) = "App $packageName"
}

/** The whole interface with a vault in memory. Nothing of the installed app is touched. */
abstract class UiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val folder = TemporaryFolder()

    protected val setup = FakeAutofillSetup()
    protected val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    protected val settings = FakeSettings()
    protected val fingerprint = FakeFingerprint()
    protected val location = VaultLocation("content://test/1", "Test.kdbx", "eins")
    protected val file = FakeVaultFile()
    protected val files = mutableMapOf(location.uri to file)
    protected val copied = mutableListOf<Pair<String, Boolean>>()
    protected var unlockMillis = 100L
    protected var brokenBackupFolder = false
    protected val restoration by lazy { StateRestorationTester(compose) }

    /** Shorter while there is nothing to wait for yet: `-e patience 300`. */
    private val patience = InstrumentationRegistry.getArguments().getString("patience")?.toLong() ?: 10_000

    /** What the user picks next in the file picker. Null: cancelled. */
    protected var pick: Uri? = null
    protected var picks = 0

    /** What is in files that are only read. */
    protected val exports = mutableMapOf<String, ByteArray>()
    protected var googleCopy: VaultCopy? = null
    protected val released = mutableListOf<String>()

    private val places = object : VaultPlaces {
        override fun store(location: VaultLocation) = VaultStore(file(location), storage(location), Clock.systemUTC())
        override fun file(location: VaultLocation) = files.getValue(location.uri)
        override fun deleteCopies(location: VaultLocation) { File(folder.root, location.dir).deleteRecursively() }
        override suspend fun endBackups() = cloud.disconnectAll()
        override fun release(uri: String) = Unit
    }

    private fun storage(location: VaultLocation) = VaultStorage(File(folder.root, location.dir))

    protected val session by lazy { runBlocking(Dispatchers.Main) { VaultSession(scope, settings, Clock.systemUTC(), 1, places) } }
    protected val dropbox = FakeDropbox()
    protected val google = FakeGoogle()
    protected var cloudConfig = CloudConfig(dropboxAppKey = "key", googleRegistered = true)
    protected var scheduled = 0
    protected val cloud by lazy {
        CloudBackup(
            cloudConfig, LinkStore(File(folder.root, "links"), FakeSealer), OAuth(cloudConfig, "eu.test", dropbox, System::currentTimeMillis), google, dropbox,
            { settings.now.location?.let { at -> storage(at).base?.let { CurrentVault("00aa11bb", it) } } }, Clock.systemUTC(), { scheduled++ }, {},
        )
    }
    protected val services by lazy {
        Services(
            scope, session, settings, fingerprint,
            files = object : PickedFiles {
                override suspend fun vault(uri: Uri) = VaultLocation(uri.toString(), "Neu.kdbx", "neu").takeIf { "nurlesen" !in uri.toString() }
                override fun folder(uri: Uri) = true
                override suspend fun read(uri: Uri) = exports[uri.toString()]
                override fun release(uri: String) { released += uri }
            },
            clock = Clock.systemUTC(), bootCount = 1, copy = { text, sensitive -> copied += text to sensitive },
            backups = { storage(it).backups() }, saveBackup = { _: BackupCopy, _: Uri -> true },
            exportVault = { vault, to -> storage(vault).latest?.let { exports[to.toString()] = it } != null },
            backupFailed = BackupMirror(scope, session, settings) { _, _ -> if (brokenBackupFolder) throw IOException() }.failed,
            cloud = cloud, google = google, googleCopy = { googleCopy },
            measureRounds = { 3 }, measureUnlock = { unlockMillis }, pickerOpened = {}, autofill = setup,
        )
    }

    /** As if the user had agreed in the browser. */
    protected fun signIn() = onMain {
        val state = cloud.signInPage(CloudService.DROPBOX).substringAfter("&state=").substringBefore("&")
        cloud.finishSignIn("eu.test://oauth/dropbox?code=c&state=$state")
    }

    private val registry = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                picks++
                val uri = pick
                compose.activity.window.decorView.post {
                    dispatchResult(requestCode, if (uri == null) Activity.RESULT_CANCELED else Activity.RESULT_OK, uri?.let { Intent().setData(it) })
                }
            }
        }
    }

    protected fun show() = show { ClearPassUi(services) }

    protected fun show(content: @Composable () -> Unit) {
        services // Created here, because it waits for the main thread.
        restoration.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides registry) { ClearPassTheme { content() } }
        }
    }

    /** Shows [vault], unlocked. */
    protected fun showOpen(vault: Vault) = showOpen(VaultCodec.encode(vault))

    protected fun showOpen(bytes: ByteArray) {
        file.content = bytes
        onMain { check(session.connect(location, TestVaults.PASSWORD) == UnlockResult.Ok) }
        show()
        compose.waitForIdle()
    }

    protected fun <T> onMain(block: suspend () -> T): T {
        session // Created here, because that waits for the main thread.
        return runBlocking { withContext(Dispatchers.Main) { block() } }
    }

    protected val open get() = session.state.value as SessionState.Open
    protected fun inFile(password: String = TestVaults.PASSWORD): Vault = VaultCodec.decode(file.content, VaultCodec.credentials(password))

    protected fun text(@StringRes id: Int, vararg args: Any) = compose.activity.getString(id, *args)
    protected fun node(@StringRes id: Int) = compose.onNodeWithText(text(id))
    protected fun icon(@StringRes id: Int) = compose.onNodeWithContentDescription(text(id))

    protected fun await(millis: Long = patience, condition: () -> Boolean) = try {
        compose.waitUntil(millis) { condition() }
    } catch (e: ComposeTimeoutException) {
        val state = session.state.value
        throw AssertionError("Waited in vain. ${state::class.simpleName}, sync ${(state as? SessionState.Open)?.sync}", e)
    }
    protected fun awaitText(text: String) = await { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    protected fun awaitText(@StringRes id: Int) = awaitText(text(id))
    protected fun isShown(text: String) = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    protected fun isShown(@StringRes id: Int) = isShown(text(id))
    protected fun hasIcon(@StringRes id: Int) = compose.onAllNodesWithContentDescription(text(id)).fetchSemanticsNodes().isNotEmpty()

    protected fun tap(@StringRes id: Int) { awaitText(id); compose.onAllNodesWithText(text(id)).onFirst().performClick() }
    protected fun tap(text: String) { awaitText(text); compose.onAllNodesWithText(text).onFirst().performClick() }
    protected fun tapIcon(@StringRes id: Int) { await { hasIcon(id) }; compose.onAllNodesWithContentDescription(text(id)).onFirst().performClick() }
    protected fun scrollAndTap(@StringRes id: Int) { awaitText(id); node(id).performScrollTo().performClick() }
    protected fun type(@StringRes label: Int, text: String) { awaitText(label); compose.onNode(hasText(text(label)) and androidx.compose.ui.test.hasSetTextAction()).performTextInput(text) }
    protected fun awaitSync(sync: SyncState) = await { (session.state.value as? SessionState.Open)?.sync == sync }

    protected fun goBack() { compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }; compose.waitForIdle() }

    @After fun stop() = scope.cancel()
}
