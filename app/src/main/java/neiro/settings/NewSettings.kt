package neiro.settings

import android.app.Application
import androidx.activity.compose.LocalActivity
import androidx.compose.material3.Badge
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.icerock.moko.resources.StringResource
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.BuildConfig
import eu.kanade.tachiyomi.ui.home.TopLevelRoute
import mihon.core.metro.metroGraph
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * The settings that get a dot until Neiro settings has been opened: each one's [title] there and the version code it
 * was released with ([since]). Entries a few releases old can go.
 */
enum class NewSetting(val title: StringResource, val since: Int) {
    SwipeCategories(MR.strings.neiro_swipe_categories, 3939),
    ShowAll(MR.strings.neiro_library_show_all, 3939),
    ShowDefault(MR.strings.neiro_library_show_default, 3939),
    ShowHidden(MR.strings.neiro_view_reveal, 3939),
    HomeAdult(MR.strings.neiro_home_adult, 3942),
    OpensOn(MR.strings.neiro_opens_on, 3943),
    CoverOpens(MR.strings.neiro_cover_opens, 3943),
    FoldRead(MR.strings.neiro_story_fold_read, 3943),
    ;

    companion object {
        /** The settings newer than version code [seen]. */
        fun after(seen: Int): List<NewSetting> = entries.filter { it.since > seen }
    }
}

/** Which version's settings the user has seen. App state, so it isn't backed up. */
@Inject
@SingleIn(AppScope::class)
class NewSettings(preferenceStore: PreferenceStore) {

    /** The version code Neiro settings was last left in, or the one first installed; 0 before that. */
    val seen = preferenceStore.getInt(Preference.appStateKey("neiro_settings_seen"), 0)

    init {
        // On a fresh install every setting is new, so none is marked
        if (!seen.isSet()) {
            val app = Injekt.get<Application>()
            val info = app.packageManager.getPackageInfo(app.packageName, 0)
            seen.set(if (info.firstInstallTime == info.lastUpdateTime) LATEST else 0)
        }
    }

    fun markSeen() = seen.set(LATEST)

    companion object {
        /** This version, or the newest setting's while its release isn't out. */
        private val LATEST = maxOf(BuildConfig.VERSION_CODE, NewSetting.entries.maxOfOrNull { it.since } ?: 0)

        val instance: NewSettings by lazy {
            Injekt.get<Application>().metroGraph<NewSettingsGraph>().newSettings
        }
    }
}

@Composable
private fun unseen(): List<NewSetting> {
    val seen by remember { NewSettings.instance.seen }.collectAsState()
    return NewSetting.after(seen)
}

/** The settings count as seen once the screen this is in is left. */
@Composable
fun MarkNewSettingsSeen() {
    val activity = LocalActivity.current
    DisposableEffect(Unit) {
        onDispose { if (activity?.isChangingConfigurations != true) NewSettings.instance.markSeen() }
    }
}

/** A dot for the More tab, the way to new settings; null while there are none. */
@Composable
internal fun newSettingsBadge(tab: TopLevelRoute): (@Composable () -> Unit)? {
    if (tab != TopLevelRoute.More || unseen().isEmpty()) return null
    return { Badge() }
}

/** A dot after a settings row's [title] when it is a new setting's, or Settings' or Neiro's on the way to one. */
@Composable
fun newSettingDot(title: String): Modifier {
    val unseen = unseen()
    if (unseen.isEmpty()) return Modifier
    val marked = title == stringResource(MR.strings.label_settings) ||
        title == stringResource(MR.strings.neiro_settings) ||
        unseen.any { title == stringResource(it.title) }
    if (!marked) return Modifier
    val color = MaterialTheme.colorScheme.error
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val description = stringResource(MR.strings.neiro_setting_new)
    return Modifier
        .semantics { stateDescription = description }
        .drawWithContent {
            drawContent()
            // In the title's end padding
            val x = if (rtl) 8.dp.toPx() else size.width - 8.dp.toPx()
            drawCircle(color, radius = 3.dp.toPx(), center = Offset(x, size.height / 2))
        }
}

@ContributesTo(AppScope::class)
interface NewSettingsGraph {
    val newSettings: NewSettings
}
