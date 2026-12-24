package eu.clearpass.app.ui.entry

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import eu.clearpass.app.R
import eu.clearpass.app.ui.components.ClearIconButton
import eu.clearpass.app.ui.components.PasswordStyle
import eu.clearpass.app.ui.theme.LocalClearColors
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** One field with its buttons. */
@Composable
fun FieldRow(label: String, buttons: @Composable RowScope.() -> Unit = {}, value: @Composable () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(label, color = LocalClearColors.current.mark, style = MaterialTheme.typography.labelMedium)
        value()
    }
    buttons()
}

/** The text decides about its direction, not the language of the app: an address stays readable in Arabic. */
@Composable
fun TextRow(label: String, text: String, buttons: @Composable RowScope.() -> Unit = {}) =
    FieldRow(label, buttons) { Text(text, color = LocalClearColors.current.heading, style = LocalTextStyle.current.copy(textDirection = TextDirection.Content)) }

/** Hidden until the user taps the eye. While hidden the text is not on the screen at all, not even for a screen reader. */
@Composable
fun PasswordRow(password: String, buttons: @Composable RowScope.() -> Unit = {}) {
    var visible by remember(password) { mutableStateOf(false) }
    FieldRow(stringResource(R.string.password), {
        if (visible) ClearIconButton(R.drawable.ic_hide, R.string.hide) { visible = false }
        else ClearIconButton(R.drawable.ic_show, R.string.show) { visible = true }
        buttons()
    }) {
        val colors = LocalClearColors.current
        if (visible) {
            Text(password, color = colors.heading, style = LocalTextStyle.current.merge(PasswordStyle))
        } else {
            val hidden = stringResource(R.string.password_hidden)
            // Always the same number of dots, so that the length stays hidden, too.
            Text("••••••••", Modifier.clearAndSetSemantics { contentDescription = hidden }, color = colors.heading)
        }
    }
}

@Composable
fun formatTime(time: Instant): String {
    val locale = LocalConfiguration.current.locales[0]
    return remember(time, locale) {
        DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withLocale(locale).withZone(ZoneId.systemDefault()).format(time)
    }
}
