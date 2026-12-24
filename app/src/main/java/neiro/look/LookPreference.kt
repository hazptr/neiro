package neiro.look

import android.app.Application
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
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
import eu.kanade.tachiyomi.ui.main.MainActivity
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
    val context = LocalContext.current
    // Without a theme picked, a look's own colours go before the system's, the app's default where there are any
    val unpicked = remember { !context.appGraph.uiPreferences.appTheme.isSet() }
    LookTheme(
        look,
        appTheme == AppTheme.DEFAULT || (unpicked && appTheme == AppTheme.MONET),
        isSystemInDarkTheme(),
        isAmoled,
    ) {
        WindowGround(look)
        CompositionLocalProvider(LocalAppLookParts provides look.appParts, content = content)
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
