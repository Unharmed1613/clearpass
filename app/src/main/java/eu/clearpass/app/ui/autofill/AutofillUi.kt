package eu.clearpass.app.ui.autofill

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.keemobile.kotpass.models.Entry
import eu.clearpass.app.R
import eu.clearpass.app.autofill.AppLink
import eu.clearpass.app.autofill.Check
import eu.clearpass.app.autofill.FillIds
import eu.clearpass.app.autofill.FillTarget
import eu.clearpass.app.autofill.Login
import eu.clearpass.app.autofill.SavePlan
import eu.clearpass.app.autofill.addLogin
import eu.clearpass.app.autofill.check
import eu.clearpass.app.autofill.linkApp
import eu.clearpass.app.autofill.matches
import eu.clearpass.app.autofill.planSave
import eu.clearpass.app.autofill.updateLogin
import eu.clearpass.app.session.SessionState
import eu.clearpass.app.session.SyncState
import eu.clearpass.app.settings.tryUpdate
import eu.clearpass.app.ui.Services
import eu.clearpass.app.ui.VaultActions
import eu.clearpass.app.ui.components.ClearScreen
import eu.clearpass.app.ui.components.ConfirmDialog
import eu.clearpass.app.ui.components.MessageDialog
import eu.clearpass.app.ui.components.MoreMenu
import eu.clearpass.app.ui.sync.EditQuestions
import eu.clearpass.app.ui.theme.LocalClearColors
import eu.clearpass.app.ui.unlock.UnlockScreen
import eu.clearpass.app.ui.vault.ItemRow
import eu.clearpass.app.ui.vault.SearchField
import eu.clearpass.app.vault.Vault
import eu.clearpass.app.vault.search
import eu.clearpass.app.vault.filledDraft
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Why clearpass came up over another app. */
sealed interface AutofillTask {
    val target: FillTarget

    /** [entryId]: already picked in Android's list. */
    class Fill(override val target: FillTarget, val ids: FillIds, val entryId: UUID?) : AutofillTask
    class Save(override val target: FillTarget, val login: Login) : AutofillTask
}

/** [name] is what the user knows the app or website by. */
@Composable
fun AutofillUi(services: Services, task: AutofillTask, name: String, onFill: (Login, title: String) -> Unit, onSaved: () -> Unit, onClose: () -> Unit) {
    val state by services.session.state.collectAsState()
    val settings by services.settings.data.collectAsState(null)
    val colors = LocalClearColors.current
    CompositionLocalProvider(LocalContentColor provides colors.body) {
        Column(Modifier.fillMaxSize().background(colors.page).windowInsetsPadding(WindowInsets.safeDrawing)) {
            when (val current = state) {
                SessionState.Loading -> Unit
                SessionState.NoVault -> LaunchedEffect(Unit) { onClose() }
                is SessionState.Locked -> ClearScreen(name, onClose) {
                    Box(Modifier.weight(1f)) { UnlockScreen(services, settings ?: return@Box, current.vaultName) }
                }
                is SessionState.Open -> {
                    // Only filling in must not ask about anything else.
                    val actions = remember { VaultActions(services).apply { askOldPassword = false; askUnknownData = false } }
                    when (task) {
                        is AutofillTask.Fill -> FillLogin(actions, current, task, name, onFill, onClose)
                        is AutofillTask.Save -> SaveLogin(actions, current, task, name, onSaved, onClose)
                    }
                }
            }
        }
    }
}

@Composable
private fun FillLogin(actions: VaultActions, open: SessionState.Open, task: AutofillTask.Fill, name: String, onFill: (Login, String) -> Unit, onClose: () -> Unit) {
    val vault = open.vault
    val target = task.target
    var linking by remember { mutableStateOf<UUID?>(null) }
    var asked by remember { mutableStateOf<UUID?>(null) }
    // Decided once: a merge in the background must not fill in anything by itself.
    var started by remember { mutableStateOf(false) }
    val untitled = stringResource(R.string.untitled)
    fun fill(entry: Entry) {
        // Can have changed by a merge since the question was asked.
        if (entry.check(target) == Check.OTHER_SIGNATURE) asked = entry.uuid
        else vault.filledDraft(entry).let { onFill(Login(it.userName, it.password), it.title.ifBlank { untitled }) }
    }
    fun pick(entry: Entry) = if (entry.check(target) == Check.FITS) fill(entry) else asked = entry.uuid
    LaunchedEffect(Unit) {
        if (started) return@LaunchedEffect
        started = true
        val given = if (task.entryId != null) vault.entry(task.entryId) else vault.matches(target).singleOrNull()
        if (given != null) pick(given)
    }

    val never = {
        actions.services.scope.launch { actions.services.settings.tryUpdate { it.copy(neverFill = it.neverFill + target.key) } }
        onClose()
    }
    ClearScreen(name, onClose, { MoreMenu(listOf(R.string.fill_never to never)) }) {
        EntryPicker(actions, vault, remember(vault) { vault.matches(target) }, Modifier.weight(1f), ::pick)
    }

    // The user has confirmed the app, so it may be filled in even if the link cannot be stored now.
    EditQuestions(actions, open) { linking?.let(vault::entry)?.let(::fill) }
    val entry = asked?.let(vault::entry) ?: return
    val close = { asked = null }
    val title = vault.filledDraft(entry).title.ifBlank { untitled }
    fun link() {
        val app = target as? FillTarget.App ?: return
        linking = entry.uuid
        close()
        actions.editEntry(entry.uuid, { fill(entry) }) {
            if (entry(entry.uuid)?.check(target) == Check.OTHER_SIGNATURE) this else linkApp(entry.uuid, AppLink(app.packageName, app.signatures), it)
        }
    }
    val packageName = (target as? FillTarget.App)?.packageName.orEmpty()
    when (entry.check(target)) {
        Check.FITS -> Unit
        Check.INSECURE -> ConfirmDialog(stringResource(R.string.fill_insecure, name), stringResource(R.string.fill_anyway), { fill(entry) }, close)
        Check.OTHER_SITE -> ConfirmDialog(
            stringResource(R.string.fill_other_site, title, name), stringResource(R.string.fill_anyway), { fill(entry) }, close, stringResource(R.string.fill_other_site_title),
            list = if ((target as FillTarget.Web).secure) emptyList() else listOf(stringResource(R.string.fill_insecure, name)),
        )
        Check.LINK_APP -> ConfirmDialog(
            stringResource(R.string.fill_link, title, name), stringResource(R.string.fill_link_yes), ::link, close, stringResource(R.string.fill_link_title), list = listOf(packageName),
        )
        Check.CONFIRM_APP -> ConfirmDialog(
            stringResource(R.string.fill_confirm_app, title, name), stringResource(R.string.fill_link_yes), ::link, close, stringResource(R.string.fill_link_title), list = listOf(packageName),
        )
        Check.OTHER_SIGNATURE -> MessageDialog(stringResource(R.string.fill_fake, name), close)
    }
}

@Composable
private fun SaveLogin(actions: VaultActions, open: SessionState.Open, task: AutofillTask.Save, name: String, onSaved: () -> Unit, onClose: () -> Unit) {
    val vault = open.vault
    var choices by remember { mutableStateOf<List<UUID>?>(null) }
    var started by remember { mutableStateOf(false) }
    var changed by remember { mutableStateOf(false) }
    val done = { changed = true }
    fun add() = actions.edit(done) { addLogin(task.target, task.login, name, it) }
    fun update(id: UUID) = actions.editEntry(id, done) { updateLogin(id, task.login, it) }
    EditQuestions(actions, open, onClose)
    LaunchedEffect(open.needsOldPassword) {
        if (open.needsOldPassword) actions.askOldPassword = true
        if (started || open.needsOldPassword) return@LaunchedEffect
        started = true
        when (val plan = vault.planSave(task.target, task.login)) {
            SavePlan.Known -> onSaved()
            SavePlan.Add -> add()
            is SavePlan.Update -> update(plan.entryId)
            is SavePlan.Ask -> choices = plan.entryIds
        }
    }
    LaunchedEffect(changed) {
        if (!changed) return@LaunchedEffect
        // Asks the session itself, [open] can be a moment behind.
        val stored = actions.services.session.state.first { it !is SessionState.Open || (it.sync != SyncState.Saving && it.sync != SyncState.NotStored) }
        if (stored is SessionState.Open) onSaved()
    }
    if (changed && open.sync == SyncState.NotStored) MessageDialog(stringResource(R.string.sync_not_stored), onClose)
    val ids = choices.takeUnless { changed }
    ClearScreen(name, onClose) {
        if (ids != null) {
            Text(stringResource(R.string.save_which), Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            LazyColumn(Modifier.weight(1f)) {
                items(ids.mapNotNull(vault::entry), { it.uuid.toString() }) { entry ->
                    val draft = vault.filledDraft(entry)
                    ItemRow(draft.title, listOf(draft.userName).filter { it.isNotEmpty() }, null, { update(entry.uuid) })
                }
                item { ItemRow(stringResource(R.string.new_entry), emptyList(), null, ::add) }
            }
        }
    }
}

/** First what fits, with a search over everything else. */
@Composable
private fun EntryPicker(actions: VaultActions, vault: Vault, fitting: List<Entry>, modifier: Modifier, onPick: (Entry) -> Unit) {
    val query = actions.search
    BackHandler(query.isNotEmpty()) { actions.search = "" }
    val found by produceState<List<Entry>?>(null, vault, query) {
        value = if (query.isBlank()) null else withContext(Dispatchers.Default) { vault.search(query) }
    }
    Column(modifier.fillMaxWidth().widthIn(max = 640.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        SearchField(query) { actions.search = it }
        val list = if (query.isBlank()) fitting else found ?: return@Column
        if (list.isEmpty()) {
            Text(stringResource(if (query.isBlank()) R.string.fill_none else R.string.search_nothing), Modifier.fillMaxWidth().padding(32.dp), textAlign = TextAlign.Center)
        } else LazyColumn(Modifier.weight(1f)) {
            items(list, { it.uuid.toString() }) { entry ->
                val draft = vault.filledDraft(entry)
                ItemRow(draft.title, listOf(draft.userName, draft.url).filter { it.isNotEmpty() }, null, { onPick(entry) })
            }
        }
    }
}
