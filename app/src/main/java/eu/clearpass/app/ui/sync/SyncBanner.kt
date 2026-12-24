package eu.clearpass.app.ui.sync

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import eu.clearpass.app.R
import eu.clearpass.app.session.SessionState
import eu.clearpass.app.session.SyncState
import eu.clearpass.app.store.KeepReason
import eu.clearpass.app.ui.Screen
import eu.clearpass.app.ui.VaultActions
import eu.clearpass.app.ui.FileDialog
import eu.clearpass.app.ui.theme.LocalClearColors

enum class SyncAction(@StringRes val label: Int) {
    RETRY(R.string.sync_retry), RESELECT(R.string.sync_reselect), NEW_PASSWORD(R.string.sync_new_password), REPLACE(R.string.sync_replace),
    BACKUPS(R.string.backups), DECIDE(R.string.sync_decide), OLD_PASSWORD(R.string.sync_decide),
}

class SyncBannerText(@StringRes val text: Int, val actions: List<SyncAction>)

/** What the user should know and can do. Null if there is nothing to say. */
fun bannerFor(sync: SyncState, needsOldPassword: Boolean): SyncBannerText? {
    val unreachable = listOf(SyncAction.RETRY, SyncAction.RESELECT)
    val accessLost = SyncBannerText(R.string.sync_access_lost, listOf(SyncAction.RESELECT, SyncAction.RETRY))
    val otherPassword = SyncBannerText(R.string.sync_password_changed, listOf(SyncAction.NEW_PASSWORD, SyncAction.REPLACE))
    if (needsOldPassword) return SyncBannerText(R.string.old_password_banner, listOf(SyncAction.OLD_PASSWORD))
    return when (sync) {
        SyncState.InFile, SyncState.Saving -> null
        SyncState.NotStored -> SyncBannerText(R.string.sync_not_stored, listOf(SyncAction.RETRY))
        is SyncState.FromDevice -> when {
            sync.accessLost -> accessLost
            sync.fileUnreadable -> otherPassword
            else -> SyncBannerText(R.string.sync_from_device, unreachable)
        }
        is SyncState.Waiting -> when (sync.reason) {
            KeepReason.UNKNOWN_DATA -> SyncBannerText(R.string.sync_unknown, listOf(SyncAction.DECIDE))
            KeepReason.MERGE_FAILED -> SyncBannerText(R.string.sync_merge_failed, listOf(SyncAction.BACKUPS, SyncAction.RETRY))
            KeepReason.REMOTE_PASSWORD_CHANGED -> otherPassword
            KeepReason.REMOTE_DAMAGED -> SyncBannerText(R.string.sync_damaged, listOf(SyncAction.REPLACE, SyncAction.RESELECT))
            KeepReason.UNREACHABLE, KeepReason.WRITE_NOT_CONFIRMED, KeepReason.STILL_CHANGING ->
                if (sync.accessLost) accessLost else SyncBannerText(R.string.sync_waiting, unreachable)
        }
    }
}

@Composable
fun SyncBanner(actions: VaultActions, open: SessionState.Open) {
    if (open.sync == SyncState.Saving) {
        val saving = stringResource(R.string.sync_saving)
        LinearProgressIndicator(Modifier.fillMaxWidth().semantics { contentDescription = saving })
    }
    val banner = bannerFor(open.sync, open.needsOldPassword) ?: return
    val colors = LocalClearColors.current
    Surface(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), RoundedCornerShape(18.dp), colors.tint, colors.heading) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp)) {
            Text(stringResource(banner.text), Modifier.padding(end = 8.dp).semantics { liveRegion = LiveRegionMode.Polite })
            FlowRow(Modifier.align(androidx.compose.ui.Alignment.End), Arrangement.spacedBy(4.dp)) {
                for (action in banner.actions) TextButton({ actions.run(action) }) { Text(stringResource(action.label), color = colors.heading) }
            }
        }
    }
}

private fun VaultActions.run(action: SyncAction) = when (action) {
    SyncAction.RETRY -> services.session.retrySave()
    SyncAction.RESELECT -> pickFile()
    SyncAction.NEW_PASSWORD -> fileDialog = FileDialog.NewPassword
    SyncAction.REPLACE -> fileDialog = FileDialog.Replace
    SyncAction.BACKUPS -> services.navigator.open(Screen.Backups)
    SyncAction.DECIDE -> askUnknownData = true
    SyncAction.OLD_PASSWORD -> askOldPassword = true
}
