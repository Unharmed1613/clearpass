package eu.clearpass.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/** The quiet colors of all clear apps under the names used here. Template: 01 Vorlagen/clear-design/app-farben. */
data class ClearColors(
    val page: Color,
    val card: Color,
    /** Empty tracks and other quiet areas on a card. */
    val soft: Color,
    /** Only for notices, so that they stand out. */
    val tint: Color,
    val action: Color,
    val onAction: Color,
    val heading: Color,
    val body: Color,
    val mark: Color,
    val error: Color,
)

private val Light = ClearColors(
    page = Color(0xFFF7F9FB), card = Color(0xFFEEF2F5), soft = Color(0xFFE0E7EC), tint = Color(0xFFC3D8E9),
    action = Color(0xFF0F304A), onAction = Color(0xFFFFFFFF), heading = Color(0xFF16222C), body = Color(0xFF47545E),
    mark = Color(0xFF2D628C), error = Color(0xFFA4161A),
)

private val Dark = ClearColors(
    page = Color(0xFF0D1216), card = Color(0xFF151B20), soft = Color(0xFF283239), tint = Color(0xFF23445D),
    action = Color(0xFFB6CFE3), onAction = Color(0xFF00070D), heading = Color(0xFFEEF2F5), body = Color(0xFFC5CDD3),
    mark = Color(0xFF8FB9DC), error = Color(0xFFFFB4AB),
)

val LocalClearColors = staticCompositionLocalOf { Light }

@Composable
fun ClearPassTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalClearColors provides if (darkTheme) Dark else Light) {
        MaterialTheme(colorScheme = if (darkTheme) ClearDark else ClearLight, content = content)
    }
}
