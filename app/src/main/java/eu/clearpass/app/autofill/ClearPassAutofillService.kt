package eu.clearpass.app.autofill

import android.app.assist.AssistStructure
import android.os.Build
import android.os.CancellationSignal
import android.service.autofill.AutofillService
import android.service.autofill.FillCallback
import android.service.autofill.FillRequest
import android.service.autofill.FillResponse
import android.service.autofill.SaveCallback
import android.service.autofill.SaveInfo
import android.service.autofill.SaveRequest
import android.view.autofill.AutofillId
import eu.clearpass.app.ClearPassApp
import eu.clearpass.app.R
import eu.clearpass.app.session.SessionState
import eu.clearpass.app.vault.filledDraft
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Answers Android when a login appears in another app. Only translates: the decisions are in [findLogin], [targetOf] and [check]. */
class ClearPassAutofillService : AutofillService() {
    private val app get() = application as ClearPassApp

    override fun onFillRequest(request: FillRequest, cancellationSignal: CancellationSignal, callback: FillCallback) {
        val structure = request.fillContexts.last().structure
        val room = if (Build.VERSION.SDK_INT >= 30) InlineRoom.of(request.inlineSuggestionsRequest) else null
        val job = app.services.scope.launch { callback.onSuccess(answer(structure, room)) }
        cancellationSignal.setOnCancelListener { job.cancel() }
    }

    /** Null: clearpass has nothing to say here. */
    private suspend fun answer(structure: AssistStructure, room: InlineRoom?): FillResponse? {
        val packageName = structure.activityComponent.packageName
        if (packageName == this.packageName) return null
        val form = findLogin(structure.fields()) ?: return null
        val target = targetOf(packageName, packageManager.signaturesOf(packageName), form.webDomain, form.webScheme) ?: return null
        val services = app.services
        if (target.key in services.settings.data.first().neverFill) return null
        services.session.state.first { it != SessionState.Loading }
        // The time may have run out while the app was frozen.
        app.autoLock.check()
        val state = services.session.state.value
        if (state == SessionState.NoVault) return null

        val response = FillResponse.Builder()
        val ids = FillIds(form.userName?.id, form.password?.id)
        // Where a new password is chosen there is nothing to fill in, only something to save.
        val fills = form.newPasswords.isEmpty() && ids.all.isNotEmpty()
        val save = form.saveInfo()
        if (!fills && save == null) return null
        if (fills) addSuggestions(response, ids, target, state, room)
        if (save != null) response.setSaveInfo(save)
        return response.build()
    }

    private fun addSuggestions(response: FillResponse.Builder, ids: FillIds, target: FillTarget, state: SessionState, room: InlineRoom?) {
        val name = target.shownName(packageManager)
        if (state !is SessionState.Open) {
            response.addDataset(askingDataset(ids, getString(R.string.fill_unlock), name, room?.spec(0), AutofillActivity.fill(this, target, ids, null)))
            return
        }
        val most = room?.let { (it.count - 1).coerceIn(0, MOST) } ?: MOST
        val shown = state.vault.matches(target).take(most)
        shown.forEachIndexed { i, entry ->
            val draft = state.vault.filledDraft(entry)
            val title = draft.title.ifBlank { getString(R.string.untitled) }
            // Never holds the password itself: Android keeps the suggestion, and it must not fill in anything once the vault is locked.
            response.addDataset(askingDataset(ids, title, draft.userName, room?.spec(i), AutofillActivity.fill(this, target, ids, entry.uuid)))
        }
        response.addDataset(askingDataset(ids, getString(R.string.fill_search), name, room?.spec(shown.size), AutofillActivity.fill(this, target, ids, null)))
    }

    private fun LoginForm<AutofillId>.saveInfo(): SaveInfo? {
        val secret = newPasswords.lastOrNull() ?: password
        val type = SaveInfo.SAVE_DATA_TYPE_USERNAME or if (secret != null) SaveInfo.SAVE_DATA_TYPE_PASSWORD else 0
        val required = (secret ?: userName)?.id ?: return null
        val others = (listOfNotNull(userName, password) + newPasswords).map { it.id }.filter { it != required }
        // The password follows on the next screen.
        val later = if (secret == null && Build.VERSION.SDK_INT >= 29) SaveInfo.FLAG_DELAY_SAVE else 0
        if (secret == null && later == 0) return null
        return SaveInfo.Builder(type, arrayOf(required)).setFlags(SaveInfo.FLAG_SAVE_ON_ALL_VIEWS_INVISIBLE or later)
            .apply { if (others.isNotEmpty()) setOptionalIds(others.toTypedArray()) }.build()
    }

    /** The user already agreed in Android's own dialog. */
    override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) {
        val structures = request.fillContexts.map { it.structure }
        val packageName = structures.last().activityComponent.packageName
        val login = typedLogin(structures.filter { it.activityComponent.packageName == packageName }.map { it.fields() })
        val target = login?.let { targetOf(packageName, packageManager.signaturesOf(packageName), it.webDomain, it.webScheme) }
        if (login == null || target == null || packageName == this.packageName) return callback.onSuccess()
        app.services.waitingLogin.put(WaitingLogin(target, login))
        val intent = AutofillActivity.save(this)
        if (Build.VERSION.SDK_INT >= 28) callback.onSuccess(AutofillActivity.sender(this, intent)) else {
            startActivity(intent)
            callback.onSuccess()
        }
    }

    private companion object {
        const val MOST = 5
    }
}
