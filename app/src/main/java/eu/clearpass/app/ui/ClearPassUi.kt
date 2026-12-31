package eu.clearpass.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.SnackbarHost
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import eu.clearpass.app.info.InfoScreen
import eu.clearpass.app.info.ThisApp
import eu.clearpass.app.session.SessionState
import eu.clearpass.app.settings.AppSettings
import eu.clearpass.app.ui.components.rememberOpenFile
import eu.clearpass.app.ui.entry.EditEntryScreen
import eu.clearpass.app.ui.entry.EntryScreen
import eu.clearpass.app.ui.entry.HistoryScreen
import eu.clearpass.app.ui.generator.GeneratorScreen
import eu.clearpass.app.ui.settings.AutofillScreen
import eu.clearpass.app.ui.settings.BackupsScreen
import eu.clearpass.app.ui.settings.ChangePasswordScreen
import eu.clearpass.app.ui.settings.ImportScreen
import eu.clearpass.app.ui.settings.SettingsScreen
import eu.clearpass.app.ui.setup.SetupScreen
import eu.clearpass.app.ui.sync.SyncBanner
import eu.clearpass.app.ui.sync.SyncDialogs
import eu.clearpass.app.ui.theme.LocalClearColors
import eu.clearpass.app.ui.unlock.UnlockScreen
import eu.clearpass.app.ui.vault.FolderScreen
import eu.clearpass.app.ui.vault.RecycleBinScreen
import eu.clearpass.app.vault.Vault

/** Shows setup, unlocking or the vault, depending on the session. */
@Composable
fun ClearPassUi(services: Services) {
    val state by services.session.state.collectAsState()
    val settings by services.settings.data.collectAsState(null)
    val colors = LocalClearColors.current
    CompositionLocalProvider(LocalContentColor provides colors.body) {
        Box(Modifier.fillMaxSize().background(colors.page).windowInsetsPadding(WindowInsets.safeDrawing)) {
            val now = settings ?: return@Box
            when (val current = state) {
                SessionState.Loading -> Unit
                SessionState.NoVault -> SetupScreen(services)
                is SessionState.Locked -> UnlockScreen(services, now, current.vaultName)
                is SessionState.Open -> OpenVault(services, now, current)
            }
        }
    }
}

@Composable
private fun OpenVault(services: Services, settings: AppSettings, open: SessionState.Open) {
    val actions = remember { VaultActions(services) }
    actions.openPicker = rememberOpenFile(services, actions::filePicked)
    val navigator = services.navigator
    val editor by services.session.editor.collectAsState()
    LaunchedEffect(open.vault, editor == null) { navigator.keepOnly { open.vault.has(it, editing = editor != null) } }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { services.session.retrySave() }

    val screen = navigator.current
    BackHandler(screen != Screen.Folder(null)) { navigator.back() }
    Column(Modifier.fillMaxSize()) {
        SyncBanner(actions, open)
        Box(Modifier.weight(1f)) {
            // Remembers only where lists were scrolled to.
            rememberSaveableStateHolder().SaveableStateProvider(screen.toString()) { CurrentScreen(screen, actions, settings, open) }
            SnackbarHost(actions.messages, Modifier.align(Alignment.BottomCenter))
        }
    }
    SyncDialogs(actions, settings, open)
}

@Composable
private fun CurrentScreen(screen: Screen, actions: VaultActions, settings: AppSettings, open: SessionState.Open) = when (screen) {
    is Screen.Folder -> FolderScreen(actions, open, screen.id)
    is Screen.Entry -> EntryScreen(actions, open.vault, screen.id)
    is Screen.History -> HistoryScreen(actions, open.vault, screen.entryId)
    Screen.EditEntry -> EditEntryScreen(actions)
    Screen.RecycleBin -> RecycleBinScreen(actions, open.vault)
    Screen.Generator -> GeneratorScreen(actions)
    Screen.Settings -> SettingsScreen(actions, settings, open)
    Screen.ChangePassword -> ChangePasswordScreen(actions, settings)
    Screen.Backups -> BackupsScreen(actions, settings, open)
    Screen.Autofill -> AutofillScreen(actions.services, settings)
    Screen.Import -> ImportScreen(actions, open.vault)
    Screen.Info -> InfoScreen(ThisApp, onBack = { actions.services.navigator.back() })
}

private fun Vault.has(screen: Screen, editing: Boolean): Boolean = when (screen) {
    is Screen.Folder -> screen.id == null || (folder(screen.id) != null && !isInRecycleBin(screen.id))
    is Screen.Entry -> entry(screen.id) != null
    is Screen.History -> entry(screen.entryId) != null
    Screen.EditEntry -> editing
    else -> true
}
