package neiro.look

import android.app.Application
import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.drawable.toDrawable
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.domain.ui.model.AppTheme
import eu.kanade.presentation.theme.themeColorScheme
import eu.kanade.tachiyomi.ui.main.MainActivity
import eu.kanade.tachiyomi.util.system.isNightMode
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import mihon.app.di.appGraph
import mihon.core.metro.metroGraph
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.getEnum
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/** The look the app is drawn in. App state: it doesn't travel with a backup. */
@Inject
@SingleIn(AppScope::class)
class LookPreferences(preferenceStore: PreferenceStore) {

    val look = preferenceStore.getEnum(Preference.appStateKey("neiro_look"), Look.LINE)

    /** The user's choice, wherever it is made. */
    fun pick(look: Look) = this.look.set(look)

    companion object {
        val instance: LookPreferences by lazy { Injekt.get<Application>().metroGraph<LookGraph>().lookPreferences }
    }
}

@ContributesTo(AppScope::class)
interface LookGraph {
    val lookPreferences: LookPreferences
}

/** [content] in the look picked, inside the app's theme; follows a change at once. */
@Composable
fun PickedLook(appTheme: AppTheme, isAmoled: Boolean, content: @Composable () -> Unit) {
    val look by remember { LookPreferences.instance.look }.collectAsState()
    LookTheme(look, isOwnTheme(appTheme), isSystemInDarkTheme(), isAmoled) {
        WindowGround(look)
        CompositionLocalProvider(LocalAppLookParts provides look.appParts, content = content)
    }
}

/** Whether a look has its own colours while the app's theme is [appTheme]. */
@Composable
internal fun isOwnTheme(appTheme: AppTheme): Boolean {
    val context = LocalContext.current
    // Without a theme picked, a look's own colours go before the system's, the app's default where there are any.
    // Picking those is no change of theme that starts the screen again, as picking another one is
    val theme = remember { context.appGraph.uiPreferences.appTheme }
    val unpicked by remember { theme.changes().filter { it == AppTheme.MONET }.map { !theme.isSet() } }
        .collectAsState(remember { !theme.isSet() })
    return isOwnTheme(appTheme, unpicked)
}

private fun isOwnTheme(appTheme: AppTheme, unpicked: Boolean) =
    appTheme == AppTheme.DEFAULT || (unpicked && appTheme == AppTheme.MONET)

/** The sign that something loads in the look picked, and its colours on [context], for a plain view. */
internal fun loadingOn(context: Context): Pair<LoadingMark, LoadingColors> {
    val look = LookPreferences.instance.look.get()
    val preferences = context.appGraph.uiPreferences
    val appTheme = preferences.appTheme.get()
    val mark = look.loading()
    return mark to look.loadingColors(
        mark = mark,
        theme = themeColorScheme(context, appTheme),
        defaultTheme = isOwnTheme(appTheme, unpicked = !preferences.appTheme.isSet()),
        dark = context.isNightMode(),
        black = preferences.themeDarkAmoled.get(),
    )
}

/** [content] in a [look] and [theme] that may not be the ones picked, for what shows them. [isOwn]: in the look's colours. */
@Composable
internal fun GivenLook(look: Look, theme: AppTheme, isOwn: Boolean, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val isDark = isSystemInDarkTheme()
    MaterialTheme(
        colorScheme = remember(context, theme, isDark) { themeColorScheme(context, theme) },
        shapes = remember { Shapes() },
        typography = remember { Typography() },
    ) {
        LookTheme(look, isOwn, isDark, remember { context.appGraph.uiPreferences.themeDarkAmoled.get() }) {
            CompositionLocalProvider(LocalAppLookParts provides look.appParts, content = content)
        }
    }
}

/** The main window in [look]'s ground: it shows behind the system bars once a change of theme restarted the screen. */
@Composable
private fun WindowGround(look: Look) {
    val window = (LocalContext.current as? MainActivity)?.window ?: return
    var changed by remember { mutableStateOf(false) }
    val ground = if (look == Look.MATERIAL) MaterialTheme.colorScheme.background else lookColors.bg
    LaunchedEffect(window, look, ground) {
        if (look == Look.MATERIAL && !changed) return@LaunchedEffect
        window.setBackgroundDrawable(ground.toArgb().toDrawable())
        changed = true
    }
}
