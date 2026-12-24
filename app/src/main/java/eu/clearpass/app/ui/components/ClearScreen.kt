package eu.clearpass.app.ui.components

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.clearpass.app.R
import eu.clearpass.app.ui.theme.LocalClearColors

/** Title bar and content. The space for system bars and keyboard is already taken off by the caller. */
@Composable
fun ClearScreen(title: String, onBack: (() -> Unit)?, actions: @Composable RowScope.() -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) ClearIconButton(R.drawable.ic_back, R.string.back, onBack)
            Text(
                title, Modifier.weight(1f).padding(horizontal = 12.dp).semantics { heading() }, color = LocalClearColors.current.heading,
                style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            actions()
        }
        content()
    }
}

/** For screens that are read from top to bottom. */
@Composable
fun ColumnScope.ScrollingContent(content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.weight(1f).fillMaxWidth(), Alignment.TopCenter) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).widthIn(max = 640.dp).padding(horizontal = 16.dp).padding(bottom = 24.dp),
            Arrangement.spacedBy(16.dp), content = content,
        )
    }
}

@Composable
fun ClearIconButton(@DrawableRes icon: Int, @StringRes label: Int, onClick: () -> Unit) = IconButton(onClick) {
    Icon(painterResource(icon), stringResource(label), tint = LocalClearColors.current.heading)
}

/** The menu behind the three dots. An item without an action does not belong into [items]. */
@Composable
fun MoreMenu(items: List<Pair<Int, () -> Unit>>) {
    var open by remember { mutableStateOf(false) }
    Box {
        ClearIconButton(R.drawable.ic_more, R.string.menu) { open = true }
        DropdownMenu(open, { open = false }) {
            for ((label, action) in items) DropdownMenuItem({ Text(stringResource(label)) }, { open = false; action() })
        }
    }
}
