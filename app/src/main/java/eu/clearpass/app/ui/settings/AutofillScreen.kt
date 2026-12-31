package eu.clearpass.app.ui.settings

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import eu.clearpass.app.R
import eu.clearpass.app.autofill.AndroidAutofillSetup
import eu.clearpass.app.autofill.ChromeState
import eu.clearpass.app.autofill.FillTarget
import eu.clearpass.app.settings.AppSettings
import eu.clearpass.app.settings.tryUpdate
import eu.clearpass.app.ui.Services
import eu.clearpass.app.ui.components.ActionRow
import eu.clearpass.app.ui.components.ClearCard
import eu.clearpass.app.ui.components.ClearIconButton
import eu.clearpass.app.ui.components.ClearScreen
import eu.clearpass.app.ui.components.ScrollingContent
import eu.clearpass.app.ui.components.SectionTitle
import eu.clearpass.app.ui.entry.FieldRow
import eu.clearpass.app.ui.theme.LocalClearColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class SetupState(val supported: Boolean, val active: Boolean, val chrome: ChromeState)

/** Shows what has to be switched on for filling in, and where clearpass keeps out. */
@Composable
fun AutofillScreen(services: Services, settings: AppSettings) {
    val context = LocalContext.current
    // Both are changed elsewhere, so look again whenever the user comes back.
    var visits by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { visits++ }
    val setup by produceState<SetupState?>(null, visits) {
        value = withContext(Dispatchers.IO) { services.autofill.run { SetupState(supported, active, chrome) } }
    }
    fun open(intent: Intent) {
        services.pickerOpened()
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            // This device has no such page.
        }
    }

    ClearScreen(stringResource(R.string.set_fill_row), { services.navigator.back() }) {
        ScrollingContent {
            Text(stringResource(R.string.fill_intro))
            val now = setup
            if (now != null && !now.supported) Text(stringResource(R.string.fill_unsupported))
            if (now != null && now.supported) ClearCard {
                ActionRow(stringResource(R.string.fill_android), stringResource(if (now.active) R.string.fill_android_on else R.string.fill_android_off)) {
                    open(AndroidAutofillSetup.chooseService(context))
                }
                when (now.chrome) {
                    ChromeState.MISSING -> Unit
                    ChromeState.TOO_OLD -> FieldRow(stringResource(R.string.fill_chrome)) { Text(stringResource(R.string.fill_chrome_old)) }
                    ChromeState.OFF -> ActionRow(stringResource(R.string.fill_chrome), stringResource(R.string.fill_chrome_off)) { open(AndroidAutofillSetup.chromeSettings()) }
                    ChromeState.ON -> ActionRow(stringResource(R.string.fill_chrome), stringResource(R.string.fill_chrome_on)) { open(AndroidAutofillSetup.chromeSettings()) }
                }
            }
            SectionTitle(stringResource(R.string.fill_never_title))
            if (settings.neverFill.isEmpty()) Text(stringResource(R.string.fill_never_none)) else ClearCard {
                for (key in settings.neverFill.sorted()) {
                    val app = key.startsWith(FillTarget.APP_KEY)
                    val id = key.substringAfter(':')
                    FieldRow(stringResource(if (app) R.string.fill_never_app else R.string.fill_never_site), {
                        ClearIconButton(R.drawable.ic_close, R.string.fill_never_remove) {
                            services.scope.launch { services.settings.tryUpdate { it.copy(neverFill = it.neverFill - key) } }
                        }
                    }) { Text(if (app) services.autofill.appName(id) else id, color = LocalClearColors.current.heading) }
                }
            }
        }
    }
}
