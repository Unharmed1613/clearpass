package eu.clearpass.app.autofill

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.os.Bundle
import android.view.View
import android.view.autofill.AutofillId
import android.view.autofill.AutofillManager
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.core.content.IntentCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModel
import eu.clearpass.app.ClearPassApp
import eu.clearpass.app.R
import eu.clearpass.app.protectScreen
import eu.clearpass.app.session.SessionState
import eu.clearpass.app.ui.autofill.AutofillTask
import eu.clearpass.app.ui.autofill.AutofillUi
import eu.clearpass.app.ui.theme.ClearPassTheme
import eu.clearpass.app.vault.EntryDraft
import eu.clearpass.app.vault.filledDraft
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/** Comes up over another app: unlocking, picking an entry, asking and saving. */
class AutofillActivity : FragmentActivity() {
    private val app get() = application as ClearPassApp

    /** Survives turning the device. */
    class Kept : ViewModel() {
        var task: AutofillTask? = null
    }
    private val kept by viewModels<Kept>()

    override fun onCreate(savedInstanceState: Bundle?) {
        protectScreen()
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        window.decorView.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        val task = kept.task ?: readTask().also { kept.task = it }
        if (task == null) return finish()
        app.autoLock.check()
        // Nothing to ask: fills in without showing anything.
        if (savedInstanceState == null) (task as? AutofillTask.Fill)?.let(::readyEntry)?.let { return fill(task, Login(it.userName, it.password), it.title) }
        setContent {
            ClearPassTheme {
                AutofillUi(app.services, task, task.target.shownName(packageManager), onFill = { login, title -> fill(task, login, title) }, onSaved = ::saved, onClose = ::finish)
            }
        }
    }

    override fun onStart() {
        app.autoLock.onShown(SCREEN)
        super.onStart()
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) app.autoLock.onHidden(SCREEN)
    }

    override fun onUserInteraction() = app.autoLock.onTouched()

    /** The entry picked in Android's list, if the vault is open and there is nothing to ask. */
    private fun readyEntry(task: AutofillTask.Fill): EntryDraft? {
        val vault = (app.services.session.state.value as? SessionState.Open)?.vault ?: return null
        return task.entryId?.let(vault::entry)?.takeIf { it.check(task.target) == Check.FITS }?.let(vault::filledDraft)
    }

    private fun fill(task: AutofillTask, login: Login, title: String) {
        val ids = (task as AutofillTask.Fill).ids
        if (!login.fills(ids)) return finish()
        // Goes through the app that is filled in, back to Android. So only what this app may get can be in here.
        setResult(Activity.RESULT_OK, Intent().putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, loginDataset(ids, login, title)))
        finish()
    }

    private fun saved() {
        Toast.makeText(this, R.string.save_done, Toast.LENGTH_SHORT).show()
        finish()
    }

    private fun readTask(): AutofillTask? {
        val packageName = intent.getStringExtra(PACKAGE)
        val host = intent.getStringExtra(HOST)
        val target = when (intent.getStringExtra(KIND)) {
            KIND_WEB -> FillTarget.Web(host ?: return null, intent.getBooleanExtra(SECURE, false))
            KIND_APP -> FillTarget.App(packageName ?: return null, intent.getStringArrayExtra(SIGNATURES).orEmpty().toSet())
            KIND_SAVE -> return app.services.waitingLogin.take()?.let { AutofillTask.Save(it.target, it.login) }
            else -> return null
        }
        fun id(name: String) = IntentCompat.getParcelableExtra(intent, name, AutofillId::class.java)
        return AutofillTask.Fill(target, FillIds(id(USER_NAME), id(PASSWORD)), intent.getStringExtra(ENTRY)?.let(UUID::fromString))
    }

    companion object {
        private const val SCREEN = "autofill"
        private const val KIND = "kind"
        private const val KIND_WEB = "web"
        private const val KIND_APP = "app"
        private const val KIND_SAVE = "save"
        private const val PACKAGE = "package"
        private const val SIGNATURES = "signatures"
        private const val HOST = "host"
        private const val SECURE = "secure"
        private const val USER_NAME = "userName"
        private const val PASSWORD = "password"
        private const val ENTRY = "entry"
        private val requests = AtomicInteger()

        /** Nothing secret in here. [entryId] null: the user picks one. */
        fun fill(context: Context, target: FillTarget, ids: FillIds, entryId: UUID?): IntentSender {
            val intent = Intent(context, AutofillActivity::class.java).putExtra(USER_NAME, ids.userName).putExtra(PASSWORD, ids.password).putExtra(ENTRY, entryId?.toString())
            when (target) {
                is FillTarget.Web -> intent.putExtra(KIND, KIND_WEB).putExtra(HOST, target.host).putExtra(SECURE, target.secure)
                is FillTarget.App -> intent.putExtra(KIND, KIND_APP).putExtra(PACKAGE, target.packageName).putExtra(SIGNATURES, target.signatures.toTypedArray())
            }
            return sender(context, intent)
        }

        /** For the login in [WaitingLogins]. */
        fun save(context: Context): Intent = Intent(context, AutofillActivity::class.java).putExtra(KIND, KIND_SAVE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        /**
         * Android hands the sender to the app that is to be filled in, which starts it and may add to the intent. So it must
         * be immutable: otherwise any app could pretend to be a website. What Android itself would add is not needed.
         */
        fun sender(context: Context, intent: Intent): IntentSender =
            PendingIntent.getActivity(context, requests.incrementAndGet(), intent, PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_IMMUTABLE).intentSender
    }
}
