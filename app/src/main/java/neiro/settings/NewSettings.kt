package neiro.settings

import android.app.Application
import androidx.activity.compose.LocalActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.icerock.moko.resources.StringResource
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.BuildConfig
import mihon.core.metro.metroGraph
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/** The pages with new settings: its [title] in Settings, and the [key] of the version it was last left in. */
enum class SettingsPage(val title: StringResource, internal val key: String) {
    NEIRO(MR.strings.neiro_settings, "neiro_settings_seen"),
    APPEARANCE(MR.strings.pref_category_appearance, "neiro_appearance_seen"),
    TRACKING(MR.strings.pref_category_tracking, "neiro_tracking_seen"),
}

/**
 * The settings that get a dot until their [page] has been opened, new or moved there: each one's [title] and the version
 * code it was released with ([since]). Entries a few releases old can go.
 */
enum class NewSetting(val title: StringResource, val since: Int, val page: SettingsPage = SettingsPage.NEIRO) {
    HomeAdult(MR.strings.neiro_home_adult, 3946),
    OpensOn(MR.strings.neiro_opens_on, 3946),
    CoverOpens(MR.strings.neiro_cover_opens, 3946),
    FoldRead(MR.strings.neiro_story_fold_read, 3946),
    LoadAhead(MR.strings.neiro_home_load_ahead, 3946),
    Gestures(MR.strings.neiro_gestures, 3946),
    Notifications(MR.strings.neiro_notifications, 3947),
    SeriesSide(MR.strings.neiro_series_side, 3947),
    Look(MR.strings.neiro_look, 3947, SettingsPage.APPEARANCE),
    AppIcon(MR.strings.neiro_icon, 3947, SettingsPage.APPEARANCE),
    HideBars(MR.strings.neiro_hide_bars, 3947),
    TrackLibrary(MR.strings.neiro_track_library, 3948, SettingsPage.TRACKING),
    MatchMangaBaka(MR.strings.neiro_match_mangabaka, 3948, SettingsPage.TRACKING),
    AskToTrack(MR.strings.neiro_tracking_ask_to_track, 4150, SettingsPage.TRACKING),
    ;

    companion object {
        /** The settings newer than the version code their page was [seen] in. */
        fun after(seen: (SettingsPage) -> Int): List<NewSetting> = entries.filter { it.since > seen(it.page) }
    }
}

/** Which version's settings the user has seen. App state, so it isn't backed up. */
@Inject
@SingleIn(AppScope::class)
class NewSettings(preferenceStore: PreferenceStore) {

    /** The version code each page was last left in, or the one first installed; 0 before that. */
    val seen = SettingsPage.entries.associateWith { preferenceStore.getInt(Preference.appStateKey(it.key), 0) }

    init {
        // On a fresh install every setting is new, so none is marked
        val unset = seen.values.filterNot { it.isSet() }
        if (unset.isNotEmpty()) {
            val app = Injekt.get<Application>()
            val info = app.packageManager.getPackageInfo(app.packageName, 0)
            unset.forEach { it.set(if (info.firstInstallTime == info.lastUpdateTime) LATEST else 0) }
        }
    }

    fun markSeen(page: SettingsPage) = seen.getValue(page).set(LATEST)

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
    val seen = remember { NewSettings.instance.seen }.mapValues { it.value.collectAsState().value }
    return NewSetting.after(seen::getValue)
}

/** The settings of [page] count as seen once the screen this is in is left. */
@Composable
fun MarkNewSettingsSeen(page: SettingsPage) {
    val activity = LocalActivity.current
    DisposableEffect(Unit) {
        onDispose { if (activity?.isChangingConfigurations != true) NewSettings.instance.markSeen(page) }
    }
}

/** More is the way to new settings. */
@Composable
internal fun hasNewSettings(): Boolean = unseen().isNotEmpty()

/** Where the last line of a row's title ends, for [newSettingDot]. */
internal fun endOf(title: TextLayoutResult): Offset {
    val last = title.lineCount - 1
    val isRtl = title.layoutInput.layoutDirection == LayoutDirection.Rtl
    val x = if (isRtl) title.size.width - title.getLineLeft(last) else title.getLineRight(last)
    return Offset(x, (title.getLineTop(last) + title.getLineBottom(last)) / 2)
}

/**
 * A dot after a settings row's [title] when it is a new setting's, or Settings' or its page's on the way to one.
 * [end] is where the title ends ([endOf]), for one that may take several lines.
 */
@Composable
fun newSettingDot(title: String, end: () -> Offset? = { null }): Modifier {
    val unseen = unseen()
    if (unseen.isEmpty()) return Modifier
    val marked = title == stringResource(MR.strings.label_settings) ||
        unseen.any { title == stringResource(it.title) || title == stringResource(it.page.title) }
    if (!marked) return Modifier
    val color = MaterialTheme.colorScheme.error
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val description = stringResource(MR.strings.neiro_setting_new)
    return Modifier
        .semantics { stateDescription = description }
        .drawWithContent {
            drawContent()
            // In the title's end padding
            val at = end()
            val x = if (at == null) size.width - 8.dp.toPx() else (16 + 8).dp.toPx() + at.x
            drawCircle(color, 3.dp.toPx(), Offset(if (rtl) size.width - x else x, at?.y ?: (size.height / 2)))
        }
}

@ContributesTo(AppScope::class)
interface NewSettingsGraph {
    val newSettings: NewSettings
}
