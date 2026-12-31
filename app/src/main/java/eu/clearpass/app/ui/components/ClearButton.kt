package eu.clearpass.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import eu.clearpass.app.R
import eu.clearpass.app.ui.theme.LocalClearColors

/** The main action of a screen. While [busy] it shows that something is going on and takes no taps. */
@Composable
fun ClearButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, busy: Boolean = false) {
    val colors = LocalClearColors.current
    Button(
        onClick, modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = enabled && !busy, shape = RoundedCornerShape(18.dp),
        colors = ButtonDefaults.buttonColors(
            colors.action, colors.onAction,
            disabledContainerColor = if (busy) colors.action else colors.soft, disabledContentColor = if (busy) colors.onAction else colors.body,
        ),
    ) {
        if (busy) {
            val working = stringResource(R.string.working)
            CircularProgressIndicator(
                Modifier.padding(end = 12.dp).size(20.dp).semantics { contentDescription = working }, color = colors.onAction, strokeWidth = 2.dp,
            )
        }
        Text(text, textAlign = TextAlign.Center)
    }
}

@Composable
fun ClearOutlinedButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) = OutlinedButton(
    onClick, modifier.fillMaxWidth().heightIn(min = 52.dp), enabled, RoundedCornerShape(18.dp),
    ButtonDefaults.outlinedButtonColors(contentColor = LocalClearColors.current.heading),
) { Text(text, textAlign = TextAlign.Center) }

/** A box for things that belong together. */
@Composable
fun ClearCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val colors = LocalClearColors.current
    Surface(modifier.fillMaxWidth(), RoundedCornerShape(18.dp), colors.card, colors.body) { Column(Modifier.padding(vertical = 4.dp), content = content) }
}

@Composable
fun SectionTitle(text: String) = Text(
    text, Modifier.padding(start = 16.dp, top = 8.dp).semantics { heading() }, color = LocalClearColors.current.mark, style = MaterialTheme.typography.titleSmall,
)

/** Title, optional second line and something at the end. */
@Composable
private fun TwoLines(title: String, detail: String?, modifier: Modifier, end: @Composable () -> Unit = {}, start: @Composable () -> Unit = {}) = Row(
    modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    start()
    Column(Modifier.weight(1f)) {
        Text(title, color = LocalClearColors.current.heading)
        if (detail != null) Text(detail, style = MaterialTheme.typography.bodyMedium)
    }
    end()
}

@Composable
fun ActionRow(title: String, detail: String? = null, onClick: () -> Unit) = TwoLines(title, detail, Modifier.clickable(role = Role.Button, onClick = onClick))

/** [quiet]: for many switches below each other, which would be too much color otherwise. */
@Composable
fun SwitchRow(title: String, on: Boolean, detail: String? = null, enabled: Boolean = true, quiet: Boolean = false, onChange: (Boolean) -> Unit) =
    TwoLines(title, detail, Modifier.toggleable(on, enabled, Role.Switch, onValueChange = onChange), end = {
        val scheme = MaterialTheme.colorScheme
        val colors = if (quiet) {
            SwitchDefaults.colors(checkedTrackColor = scheme.tertiaryContainer, checkedThumbColor = scheme.onTertiaryContainer)
        } else SwitchDefaults.colors()
        Switch(on, null, enabled = enabled, colors = colors)
    })

@Composable
fun CheckRow(title: String, on: Boolean, onChange: (Boolean) -> Unit) =
    TwoLines(title, null, Modifier.toggleable(on, role = Role.Checkbox, onValueChange = onChange), start = { Checkbox(on, null) })

@Composable
fun ChoiceRow(title: String, selected: Boolean, onClick: () -> Unit) =
    TwoLines(title, null, Modifier.selectable(selected, role = Role.RadioButton, onClick = onClick), start = { RadioButton(selected, null) })
