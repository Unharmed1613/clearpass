package eu.clearpass.app.ui.generator

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import eu.clearpass.app.R
import eu.clearpass.app.generate.PassphraseOptions
import eu.clearpass.app.generate.PasswordGenerator
import eu.clearpass.app.generate.PasswordOptions
import eu.clearpass.app.ui.VaultActions
import eu.clearpass.app.ui.components.ChoiceRow
import eu.clearpass.app.ui.components.ClearButton
import eu.clearpass.app.ui.components.ClearCard
import eu.clearpass.app.ui.components.ClearIconButton
import eu.clearpass.app.ui.components.PasswordStyle
import eu.clearpass.app.ui.components.ClearOutlinedButton
import eu.clearpass.app.ui.components.ClearScreen
import eu.clearpass.app.ui.components.ScrollingContent
import eu.clearpass.app.ui.components.SwitchRow
import eu.clearpass.app.ui.theme.LocalClearColors
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Opened from the editor it hands the result over, otherwise it can only be copied. */
@Composable
fun GeneratorScreen(actions: VaultActions) {
    val services = actions.services
    val session = services.session
    val context = LocalContext.current
    val editor by session.editor.collectAsState()
    val systemLanguage = LocalConfiguration.current.locales[0].language
    val generator = remember { PasswordGenerator() }
    var useWords by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf(PasswordOptions()) }
    var phrase by remember { mutableStateOf(PassphraseOptions()) }
    var language by remember { mutableStateOf(if (systemLanguage == "de") "de" else "en") }
    var attempt by remember { mutableIntStateOf(0) }

    val words by produceState(emptyList<String>(), language) { value = withContext(Dispatchers.IO) { WordLists.load(context, language) } }
    val result = remember(useWords, password, phrase, words, attempt) {
        if (!useWords) generator.password(password) else if (words.isEmpty()) "" else generator.passphrase(phrase, words)
    }

    ClearScreen(stringResource(R.string.generator), { services.navigator.back() }) {
        ScrollingContent {
            ClearCard {
                Row(Modifier.padding(start = 16.dp, end = 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    Text(
                        result, Modifier.weight(1f).padding(vertical = 12.dp), color = LocalClearColors.current.heading,
                        style = MaterialTheme.typography.titleMedium.merge(PasswordStyle),
                    )
                    ClearIconButton(R.drawable.ic_generate, R.string.gen_again) { attempt++ }
                }
            }
            ClearCard {
                ChoiceRow(stringResource(R.string.gen_password), !useWords) { useWords = false }
                ChoiceRow(stringResource(R.string.gen_words), useWords) { useWords = true }
            }
            if (useWords) PhraseOptions(phrase, { phrase = it }, language, { language = it }) else CharacterOptions(password) { password = it }
        }
        Column(Modifier.align(Alignment.CenterHorizontally).widthIn(max = 640.dp).fillMaxWidth().padding(16.dp), Arrangement.spacedBy(8.dp)) {
            if (editor != null) ClearButton(stringResource(R.string.gen_use), {
                session.editor.value?.let { session.changeDraft(it.draft.copy(password = result)) }
                services.navigator.back()
            }, enabled = result.isNotEmpty())
            ClearOutlinedButton(stringResource(R.string.gen_copy), { services.copy(result, true) }, enabled = result.isNotEmpty())
        }
    }
}

@Composable
private fun CharacterOptions(options: PasswordOptions, onChange: (PasswordOptions) -> Unit) {
    val kinds = listOf(options.upper, options.lower, options.digits, options.symbols).count { it }

    /** The last one cannot be switched off: there would be nothing left to make a password from. */
    @Composable
    fun Kind(label: Int, on: Boolean, change: (Boolean) -> PasswordOptions) =
        SwitchRow(stringResource(label), on, enabled = !on || kinds > 1, quiet = true) { onChange(change(it)) }
    ClearCard {
        NumberSlider(stringResource(R.string.gen_length, options.length), options.length, PasswordGenerator.LENGTHS) { onChange(options.copy(length = it)) }
        Kind(R.string.gen_upper, options.upper) { options.copy(upper = it) }
        Kind(R.string.gen_lower, options.lower) { options.copy(lower = it) }
        Kind(R.string.gen_digits, options.digits) { options.copy(digits = it) }
        Kind(R.string.gen_symbols, options.symbols) { options.copy(symbols = it) }
        SwitchRow(stringResource(R.string.gen_lookalikes), options.avoidLookalikes, quiet = true) { onChange(options.copy(avoidLookalikes = it)) }
    }
}

@Composable
private fun PhraseOptions(options: PassphraseOptions, onChange: (PassphraseOptions) -> Unit, language: String, onLanguage: (String) -> Unit) {
    ClearCard {
        NumberSlider(stringResource(R.string.gen_word_count, options.words), options.words, PasswordGenerator.WORDS) { onChange(options.copy(words = it)) }
        OutlinedTextField(
            options.separator, { onChange(options.copy(separator = it.take(3))) }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            label = { Text(stringResource(R.string.gen_separator)) }, singleLine = true,
        )
        SwitchRow(stringResource(R.string.gen_capitalize), options.capitalize) { onChange(options.copy(capitalize = it)) }
    }
    ClearCard {
        ChoiceRow(stringResource(R.string.gen_german), language == "de") { onLanguage("de") }
        ChoiceRow(stringResource(R.string.gen_english), language == "en") { onLanguage("en") }
    }
}

@Composable
private fun NumberSlider(label: String, value: Int, range: IntRange, onChange: (Int) -> Unit) = Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
    Text(label, color = LocalClearColors.current.heading)
    Slider(
        value.toFloat(), { if (it.roundToInt() != value) onChange(it.roundToInt()) }, Modifier.semantics { contentDescription = label },
        valueRange = range.first.toFloat()..range.last.toFloat(), steps = range.last - range.first - 1,
        // More than a hundred ticks would only be a second line.
        colors = SliderDefaults.colors(inactiveTrackColor = LocalClearColors.current.soft, activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent),
    )
}
