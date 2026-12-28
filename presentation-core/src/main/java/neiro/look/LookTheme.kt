package neiro.look

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember

/**
 * [content] in [look], over the theme around it; [defaultTheme]: that is the app's default theme, whose colours a look
 * replaces with its own. Always the same calls whatever the look, so a change of look keeps every screen's state.
 */
@Composable
fun LookTheme(look: Look, defaultTheme: Boolean, dark: Boolean, black: Boolean, content: @Composable () -> Unit) {
    val style = look.style
    val theme = MaterialTheme.colorScheme
    val colors = remember(style, theme, defaultTheme, dark, black) {
        style.colorsOver(theme, defaultTheme, dark, black)
    }
    val typography = MaterialTheme.typography
    val shapes = MaterialTheme.shapes
    CompositionLocalProvider(
        LocalLook provides look,
        LocalLookParts provides style.parts,
        LocalLookColors provides colors,
    ) {
        MaterialTheme(
            colorScheme = remember(style, theme, colors) { style.scheme(theme, colors) },
            motionScheme = style.motion.scheme,
            shapes = remember(style, shapes) { style.shapes(shapes) },
            typography = remember(style, typography) { style.typography(typography) },
            content = content,
        )
    }
}
