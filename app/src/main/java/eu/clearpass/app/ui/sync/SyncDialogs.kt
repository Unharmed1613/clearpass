package eu.clearpass.app.ui.sync

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import eu.clearpass.app.R
import eu.clearpass.app.merge.NoticeKind
import eu.clearpass.app.session.SessionState
import eu.clearpass.app.session.SyncState
import eu.clearpass.app.settings.AppSettings
import eu.clearpass.app.store.KeepReason
import eu.clearpass.app.ui.FileDialog
import eu.clearpass.app.ui.Screen
import eu.clearpass.app.ui.VaultActions
import eu.clearpass.app.ui.components.ConfirmDialog
import eu.clearpass.app.ui.components.MessageDialog
import eu.clearpass.app.ui.components.PasswordDialog
import eu.clearpass.app.ui.theme.LocalClearColors
import kotlinx.coroutines.launch

/** At most one dialog at a time: first what the user asked for, then what stops them from working, then news. */
@Composable
fun SyncDialogs(actions: VaultActions, settings: AppSettings, open: SessionState.Open) {
    val fileDialog = actions.fileDialog
    val unknownData = (open.sync as? SyncState.Waiting)?.reason == KeepReason.UNKNOWN_DATA
    when {
        fileDialog != null -> VaultFileDialog(actions, fileDialog)
        open.needsOldPassword && actions.askOldPassword -> OldPasswordDialog(actions)
        unknownData && actions.askUnknownData -> UnknownDataDialog(actions, open.vault.unknownElements)
        open.notices.isNotEmpty() || open.draftWasSaved -> NoticesDialog(actions, open)
        else -> FasterUnlockDialog(actions, settings, open)
    }
}

/** Only what an attempt to change something has to ask first. [onRefused]: the user does not want to decide now or wants no change. */
@Composable
fun EditQuestions(actions: VaultActions, open: SessionState.Open, onRefused: () -> Unit) {
    val unknownData = (open.sync as? SyncState.Waiting)?.reason == KeepReason.UNKNOWN_DATA
    when {
        open.needsOldPassword && actions.askOldPassword -> OldPasswordDialog(actions, onRefused)
        unknownData && actions.askUnknownData -> UnknownDataDialog(actions, open.vault.unknownElements, onRefused)
    }
}

@Composable
private fun VaultFileDialog(actions: VaultActions, dialog: FileDialog) {
    val session = actions.services.session
    val close = { actions.fileDialog = null }
    when (dialog) {
        is FileDialog.Message -> MessageDialog(stringResource(dialog.text), close)
        FileDialog.Replace -> ConfirmDialog(
            stringResource(R.string.sync_replace_question), stringResource(R.string.sync_replace), { session.replaceUnreadableFile(); close() }, close,
        )
        FileDialog.NewPassword -> PasswordDialog(
            null, stringResource(R.string.file_password), actions.services.scope,
            { password -> actions.whileOpen { if (session.useFilePassword(password)) null else R.string.file_password_wrong } }, close, close,
        )
        is FileDialog.PasswordOf -> PasswordDialog(
            null, stringResource(R.string.file_password), actions.services.scope,
            { password -> actions.whileOpen { actions.moveTo(dialog.picked, password) } }, close, { actions.dropPicked(dialog.picked) },
        )
    }
}

@Composable
private fun OldPasswordDialog(actions: VaultActions, onRefused: () -> Unit = {}) {
    val services = actions.services
    var discarding by remember { mutableStateOf(false) }
    if (discarding) {
        ConfirmDialog(
            stringResource(R.string.set_other_vault_waiting), stringResource(R.string.discard),
            { services.scope.launch { actions.whileOpen { services.session.discardPending(); null }?.let { actions.fileDialog = FileDialog.Message(it) } } },
            { discarding = false },
        )
        return
    }
    PasswordDialog(
        stringResource(R.string.old_password_text), stringResource(R.string.old_password), services.scope,
        { password -> actions.whileOpen { if (services.session.recoverPending(password)) null else R.string.old_password_wrong } },
        onDone = {}, onDismiss = { actions.askOldPassword = false; onRefused() },
        title = stringResource(R.string.old_password_title), confirm = stringResource(R.string.old_password_use),
        dismiss = stringResource(R.string.old_password_later), extra = stringResource(R.string.discard) to { discarding = true },
    )
}

@Composable
private fun UnknownDataDialog(actions: VaultActions, names: Set<String>, onRefused: () -> Unit = {}) = ConfirmDialog(
    stringResource(R.string.unknown_text),
    stringResource(R.string.unknown_save), actions::acceptUnknownLoss, { actions.keepUnknownData(); onRefused() },
    stringResource(R.string.unknown_title), stringResource(R.string.unknown_keep), names.sorted(),
)

@Composable
private fun NoticesDialog(actions: VaultActions, open: SessionState.Open) {
    val session = actions.services.session
    AlertDialog(
        onDismissRequest = session::noticesSeen,
        title = if (open.notices.isEmpty()) null else ({ Text(stringResource(R.string.notices_title)) }),
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                if (open.draftWasSaved) Text(stringResource(R.string.draft_saved))
                for ((kind, notices) in open.notices.groupBy { it.kind }) {
                    Text(stringResource(kind.text))
                    for (notice in notices) Text(
                        notice.title.ifBlank { stringResource(R.string.untitled) },
                        Modifier.fillMaxWidth().clickable(enabled = open.vault.entry(notice.entryId) != null) {
                            session.noticesSeen()
                            actions.services.navigator.open(Screen.Entry(notice.entryId))
                        }.heightIn(min = 48.dp).wrapContentHeight().padding(horizontal = 8.dp),
                        color = LocalClearColors.current.mark,
                    )
                }
            }
        },
        confirmButton = { TextButton(session::noticesSeen) { Text(stringResource(R.string.ok)) } },
    )
}

private val NoticeKind.text: Int
    get() = when (this) {
        NoticeKind.EDITED_ON_BOTH -> R.string.notice_both
        NoticeKind.KEPT_DESPITE_DELETION -> R.string.notice_kept
        NoticeKind.RESTORED_FROM_DEVICE -> R.string.notice_restored
    }
