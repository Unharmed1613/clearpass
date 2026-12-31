package eu.clearpass.app.ui.settings

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import eu.clearpass.app.R
import eu.clearpass.app.cloud.CloudLink
import eu.clearpass.app.cloud.CloudMessage
import eu.clearpass.app.cloud.CloudProblem
import eu.clearpass.app.cloud.CloudService
import eu.clearpass.app.cloud.GoogleGrant
import eu.clearpass.app.cloud.SaveResult
import eu.clearpass.app.ui.Services
import eu.clearpass.app.ui.components.ActionRow
import eu.clearpass.app.ui.components.ClearCard
import eu.clearpass.app.ui.components.ConfirmDialog
import eu.clearpass.app.ui.components.SectionTitle
import eu.clearpass.app.ui.entry.formatTime
import eu.clearpass.app.ui.setup.ErrorText
import eu.clearpass.app.ui.theme.LocalClearColors
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.launch

/** The backups that clearpass makes by itself. Not there as long as no service is offered. */
@Composable
fun CloudSection(services: Services) {
    val cloud = services.cloud
    val links by cloud.links.collectAsState()
    val offered = CloudService.entries.filter { service -> service in cloud.config.services || links.any { it.service == service } }
    if (offered.isEmpty()) return
    val connect = rememberConnect(services)
    var asking by remember { mutableStateOf<CloudService?>(null) }
    var cutting by remember { mutableStateOf<CloudService?>(null) }
    var saving by remember { mutableStateOf<CloudService?>(null) }

    SectionTitle(stringResource(R.string.cloud_section))
    Text(stringResource(R.string.cloud_text))
    CloudMessageText(services)
    for (service in offered) ClearCard {
        val link = links.firstOrNull { it.service == service }
        if (link == null) {
            // Told once, before anything can leave the device.
            ActionRow(stringResource(R.string.cloud_connect, service.title)) { if (links.isEmpty()) asking = service else connect(service) }
        } else {
            val again = link.problem == CloudProblem.SIGN_IN_AGAIN
            ActionRow(service.title + link.account?.let { " ($it)" }.orEmpty(), statusOf(link) + "\n" + stringResource(if (again) R.string.cloud_sign_in_again else if (saving == service) R.string.cloud_saving else R.string.cloud_save_now)) {
                if (again) connect(service) else if (saving == null) {
                    saving = service
                    cloud.messageShown()
                    services.scope.launch {
                        val result = cloud.save(only = service)[service]
                        saving = null
                        // Everything else is told where the service stands.
                        if (result == SaveResult.SAVED) cloud.tell(CloudMessage.SAVED) else if (result == SaveResult.FAILED) cloud.tell(CloudMessage.NOT_SAVED)
                    }
                }
            }
            ActionRow(stringResource(R.string.cloud_disconnect)) { cutting = service }
        }
    }
    asking?.let { service ->
        ConfirmDialog(
            stringResource(R.string.cloud_ask, service.title), stringResource(R.string.cloud_connect_confirm), { asking = null; connect(service) }, { asking = null },
            title = stringResource(R.string.cloud_connect, service.title),
        )
    }
    cutting?.let { service ->
        ConfirmDialog(stringResource(R.string.cloud_disconnect_ask, service.title), stringResource(R.string.cloud_disconnect), {
            cutting = null
            cloud.messageShown()
            services.scope.launch {
                try {
                    cloud.disconnect(service)
                } catch (_: IOException) {
                    // The device is full. The service is still shown as connected.
                }
            }
        }, { cutting = null })
    }
}

@Composable
private fun statusOf(link: CloudLink): String {
    val saved = link.savedAt?.let { stringResource(R.string.cloud_saved_at, formatTime(Instant.ofEpochMilli(it))) } ?: stringResource(R.string.cloud_never_saved)
    val problem = when (link.problem) {
        null -> return saved
        CloudProblem.NO_ANSWER -> R.string.cloud_failed
        CloudProblem.STORAGE_FULL -> R.string.cloud_full
        CloudProblem.SIGN_IN_AGAIN -> R.string.cloud_signed_out
    }
    return saved + "\n" + stringResource(problem)
}

/** What came of the last thing the user did here. Gone with the screen. */
@Composable
fun CloudMessageText(services: Services) {
    val message by services.cloud.message.collectAsState()
    DisposableEffect(Unit) { onDispose { services.cloud.messageShown() } }
    when (message) {
        null -> Unit
        CloudMessage.CONNECTED -> Text(stringResource(R.string.cloud_connected), color = LocalClearColors.current.heading)
        CloudMessage.SAVED -> Text(stringResource(R.string.backups_saved), color = LocalClearColors.current.heading)
        CloudMessage.NOT_CONNECTED -> ErrorText(R.string.cloud_not_connected)
        CloudMessage.NOT_SAVED -> ErrorText(R.string.cloud_not_saved)
        CloudMessage.NO_BACKUPS -> ErrorText(R.string.cloud_no_backups)
        CloudMessage.NOT_READ -> ErrorText(R.string.cloud_not_read)
        CloudMessage.NO_PLAY_SERVICES -> ErrorText(R.string.cloud_no_play_services)
    }
}

/** Signs in: in the browser for Koofr and Dropbox, in Google's own window for Drive. The first backup follows at once. */
@Composable
fun rememberConnect(services: Services): (CloudService) -> Unit {
    val context = LocalContext.current
    val cloud = services.cloud
    val google = services.google
    suspend fun finish(grant: GoogleGrant?) {
        if (grant !is GoogleGrant.Granted) return cloud.tell(CloudMessage.NOT_CONNECTED)
        cloud.finishGoogle(grant.token)
        cloud.save()
    }
    val window = rememberLauncherForActivityResult(StartIntentSenderForResult()) { answer -> services.scope.launch { finish(google.grantFrom(answer.data)) } }
    return { service ->
        cloud.messageShown()
        services.scope.launch {
            try {
                if (service != CloudService.GOOGLE_DRIVE) {
                    val page = Uri.parse(cloud.signInPage(service))
                    // Not the same as leaving the app: signing in takes a while.
                    services.pickerOpened()
                    context.startActivity(Intent(Intent.ACTION_VIEW, page))
                } else if (!google.available()) {
                    cloud.tell(CloudMessage.NO_PLAY_SERVICES)
                } else {
                    val grant = google.authorize()
                    if (grant is GoogleGrant.Ask) {
                        services.pickerOpened()
                        window.launch(IntentSenderRequest.Builder(grant.window.intentSender).build())
                    } else finish(grant)
                }
            } catch (_: IOException) {
                cloud.tell(CloudMessage.NOT_CONNECTED)
            } catch (_: ActivityNotFoundException) {
                cloud.tell(CloudMessage.NOT_CONNECTED)
            }
        }
    }
}
