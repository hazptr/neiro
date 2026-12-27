package neiro.look

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.domain.ui.model.AppTheme
import eu.kanade.domain.ui.model.ThemeMode
import eu.kanade.tachiyomi.util.system.isNightMode
import mihon.app.di.appGraph
import tachiyomi.core.common.preference.Preference
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * What was picked of the app's colors and isn't stored yet, null where nothing was. The whole app is drawn in it
 * ([PickedLook]): Mihon starts the screen again for each of these once it is stored, so all are stored in one go when the
 * user is done, and the draft stays until the app is drawn from what is stored.
 */
@Immutable
internal data class LookDraft(
    val theme: AppTheme? = null,
    val mode: ThemeMode? = null,
    val isBlack: Boolean? = null,
    val isStored: Boolean = false,
) {
    /** Only what isn't stored as it is already. */
    fun storeIn(preferences: UiPreferences) {
        preferences.appTheme.store(theme)
        preferences.themeDarkAmoled.store(isBlack)
        preferences.themeMode.store(mode)
    }

    private fun <T> Preference<T>.store(value: T?) {
        if (value != null && (value != get() || !isSet())) set(value)
    }

    companion object {
        var current: LookDraft? by mutableStateOf(null)
            private set

        fun change(change: (LookDraft) -> LookDraft) {
            current = change(current ?: LookDraft()).copy(isStored = false)
        }

        fun store() {
            val draft = current ?: return
            draft.storeIn(Injekt.get<Application>().appGraph.uiPreferences)
            current = draft.copy(isStored = true)
        }

        fun drop() {
            current = null
        }
    }
}

/** Stores the draft once the page this is on is gone for good, its way out over; not when only the activity goes. */
@Composable
internal fun StoreDraftOnLeave() {
    val _ = viewModel { DraftPage() }
}

private class DraftPage : ViewModel() {
    override fun onCleared() = LookDraft.store()
}

@Composable
internal fun pickedTheme(): AppTheme = LookDraft.current?.theme ?: stored { it.appTheme }

@Composable
internal fun pickedMode(): ThemeMode = LookDraft.current?.mode ?: stored { it.themeMode }

@Composable
internal fun pickedBlack(): Boolean = LookDraft.current?.isBlack ?: stored { it.themeDarkAmoled }

@Composable
private fun <T> stored(preference: (UiPreferences) -> Preference<T>): T {
    val context = LocalContext.current
    return remember { preference(context.appGraph.uiPreferences) }.collectAsState().value
}

/** Whether the app is dark with this draft; following the phone, that is what the phone has now. */
@Composable
internal fun LookDraft?.isDark(): Boolean = when (this?.mode) {
    null -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
    ThemeMode.SYSTEM -> isPhoneDark(LocalContext.current, LocalConfiguration.current)
}

/** The activity's own [configuration] may be the app's choice, but a change of the phone's comes with a new one. */
@Composable
private fun isPhoneDark(context: Context, configuration: Configuration): Boolean =
    remember(context, configuration) { context.applicationContext.isNightMode() }

/** [content] as if the phone was dark or not, for all that asks [isSystemInDarkTheme]. */
@Composable
internal fun Lit(isDark: Boolean, content: @Composable () -> Unit) {
    val configuration = LocalConfiguration.current
    val lit = remember(configuration, isDark) {
        val night = if (isDark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        if (configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == night) {
            configuration
        } else {
            Configuration(configuration).apply {
                uiMode = uiMode and Configuration.UI_MODE_NIGHT_MASK.inv() or night
            }
        }
    }
    CompositionLocalProvider(LocalConfiguration provides lit, content = content)
}
