package eu.clearpass.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import eu.clearpass.app.ui.theme.ClearPassTheme
import eu.clearpass.app.ui.theme.LocalClearColors

/** Placeholder until the real screens exist. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            ClearPassTheme {
                val colors = LocalClearColors.current
                Box(Modifier.fillMaxSize().background(colors.page).padding(32.dp), Alignment.Center) {
                    Text(stringResource(R.string.start_placeholder), color = colors.heading, textAlign = TextAlign.Center)
                }
            }
        }
    }
}
