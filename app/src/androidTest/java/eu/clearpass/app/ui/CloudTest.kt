package eu.clearpass.app.ui

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import eu.clearpass.app.R
import eu.clearpass.app.TestVaults
import eu.clearpass.app.cloud.CloudConfig
import eu.clearpass.app.cloud.CloudLink
import eu.clearpass.app.cloud.CloudService
import eu.clearpass.app.cloud.KeystoreSealer
import eu.clearpass.app.cloud.LinkStore
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudTest : UiTest() {
    private fun showBackups() {
        showOpen(TestVaults.empty())
        onMain { services.navigator.open(Screen.Backups) }
        awaitText(R.string.backup_export)
    }

    @Test fun withoutARegistrationThereIsNoCloud() {
        cloudConfig = CloudConfig()
        showBackups()
        assertFalse(isShown(R.string.cloud_section))
    }

    @Test fun connectingTellsWhatItMeansAndSavesAtOnce() {
        showBackups()
        tap(text(R.string.cloud_connect, "Google Drive"))
        awaitText(text(R.string.cloud_ask, "Google Drive"))
        assertTrue(cloud.links.value.isEmpty())
        tap(R.string.cloud_connect_confirm)
        awaitText(R.string.cloud_connected)
        assertEquals("ich@example.org", cloud.links.value.single().account)
    }

    @Test fun savingAndCutting() {
        showBackups()
        signIn()
        awaitText(R.string.cloud_connected)
        compose.onNodeWithText(text(R.string.cloud_save_now), substring = true).performScrollTo().performClick()
        awaitText(R.string.backups_saved)
        assertArrayEquals(file.content, dropbox.files.values.single())
        dropbox.full = true
        compose.onNodeWithText(text(R.string.cloud_save_now), substring = true).performScrollTo().performClick()
        await { isShown(R.string.cloud_full) }
        scrollAndTap(R.string.cloud_disconnect)
        awaitText(text(R.string.cloud_disconnect_ask, "Dropbox"))
        compose.onAllNodesWithText(text(R.string.cloud_disconnect)).onLast().performClick()
        await { cloud.links.value.isEmpty() }
        assertEquals(1, dropbox.files.size)
    }

    @Test fun theBrowserFindsTheWayBack() {
        val context = compose.activity
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("${context.packageName}://oauth/koofr?code=c")).addCategory(Intent.CATEGORY_BROWSABLE)
        val found = context.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
        assertEquals(listOf("eu.clearpass.app.MainActivity"), found.map { it.activityInfo.name })
    }

    @Test fun theKeystoreKeepsTheSignIn() {
        val links = File(folder.root, "sealed")
        LinkStore(links, KeystoreSealer).connect(CloudLink(CloudService.DROPBOX, accessToken = "geheim"))
        assertFalse("geheim" in String(links.readBytes(), Charsets.ISO_8859_1))
        assertEquals("geheim", LinkStore(links, KeystoreSealer).links.value.single().accessToken)
    }
}
