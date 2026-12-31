package neiro.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.icerock.moko.resources.StringResource
import eu.kanade.presentation.more.settings.Preference
import eu.kanade.presentation.more.settings.screen.SearchableSettings
import eu.kanade.presentation.more.settings.screen.SettingsLibraryScreen
import eu.kanade.presentation.more.settings.widget.TextPreferenceWidget
import kotlinx.serialization.Serializable
import mihon.app.di.appGraph
import mihon.core.navigation.LocalNavigator
import neiro.gestures.CoverAction
import neiro.gestures.Gesture
import neiro.gestures.GesturePreferences
import neiro.gestures.TabGesture
import neiro.home.HomePreferences
import neiro.home.HomeTabs
import neiro.library.hasName
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.DISABLED_ALPHA
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState

/** Every gesture and what it does; some can change. */
@Serializable
data object GesturesScreen : SearchableSettings {

    @ReadOnlyComposable
    @Composable
    override fun getTitleRes() = MR.strings.neiro_gestures

    @Composable
    override fun getPreferences(): List<Preference> {
        val context = LocalContext.current
        val preferences = GesturePreferences.instance
        val saved by HomePreferences.instance.tabs.collectAsState()
        val bar = HomeTabs.parse(saved)
        val tabs = TabGesture.entries.filter { it.tab in bar }
        val hasName = remember { context.appGraph.libraryPreferences.displayMode }.collectAsState().value.hasName
        return listOf(
            group(
                MR.strings.neiro_gesture_covers,
                listOf(
                    Preference.PreferenceItem.ListPreference(
                        preference = preferences.doubleTapCover,
                        entries = CoverAction.DOUBLE_TAP.associateWith { stringResource(it.title) },
                        title = stringResource(MR.strings.neiro_gesture_double_tap_cover),
                    ),
                    if (hasName) {
                        Preference.PreferenceItem.ListPreference(
                            preference = preferences.holdCover,
                            entries = CoverAction.HOLD.associateWith { stringResource(it.title) },
                            title = stringResource(MR.strings.neiro_gesture_hold_cover),
                        )
                    } else {
                        // Nothing else there selects
                        row(stringResource(MR.strings.neiro_gesture_hold_cover), CoverAction.SELECT.title)
                    },
                ),
            ),
            group(
                MR.strings.neiro_tabs,
                tabs.mapNotNull { tab ->
                    val does = tab.hold ?: return@mapNotNull null
                    Preference.PreferenceItem.ListPreference(
                        preference = preferences.holdTab(tab),
                        entries = mapOf(
                            true to stringResource(does),
                            false to stringResource(CoverAction.NOTHING.title),
                        ),
                        title = stringResource(MR.strings.neiro_gesture_hold, stringResource(HomeTabs.title(tab.tab))),
                    )
                } + tabs.map {
                    row(
                        stringResource(MR.strings.neiro_gesture_tap_again, stringResource(HomeTabs.title(it.tab))),
                        it.again,
                    )
                } + fixed(MR.strings.neiro_tabs),
            ),
            group(MR.strings.neiro_home, fixed(MR.strings.neiro_home)),
            group(
                MR.strings.label_library,
                fixed(MR.strings.label_library, without = Gesture.LIBRARY_NAME.takeIf { !hasName }),
            ),
            group(MR.strings.neiro_live_series_page, fixed(MR.strings.neiro_live_series_page) + chapterSwipe()),
            group(MR.strings.pref_category_reader, fixed(MR.strings.pref_category_reader)),
            group(MR.strings.browse, fixed(MR.strings.browse)),
        )
    }

    /** Mihon's own settings for it. */
    @Composable
    private fun chapterSwipe(): Preference.PreferenceItem<out Any, out Any> {
        val navigator = LocalNavigator.current
        val setting = stringResource(MR.strings.pref_chapter_swipe_start)
        return Preference.PreferenceItem.TextPreference(
            title = stringResource(MR.strings.neiro_gesture_swipe_chapter),
            subtitle = stringResource(MR.strings.label_settings),
            onClick = {
                SearchableSettings.highlightKey = setting
                navigator.push(SettingsLibraryScreen)
            },
        )
    }

    @Composable
    private fun group(title: StringResource, items: List<Preference.PreferenceItem<out Any, out Any>>) =
        Preference.PreferenceGroup(title = stringResource(title), preferenceItems = items)

    @Composable
    private fun fixed(place: StringResource, without: Gesture? = null) =
        Gesture.entries.filter { place in it.places && it != without }.map { row(stringResource(it.title), it.does) }

    /** One that can't change, on one line and disabled; those that can have what they do under them. */
    @Composable
    private fun row(title: String, does: StringResource): Preference.PreferenceItem<out Any, out Any> {
        val text = stringResource(does)
        return Preference.PreferenceItem.CustomPreference(title) {
            TextPreferenceWidget(
                title = title,
                enabled = false,
                widget = {
                    Text(
                        text = text,
                        modifier = Modifier.widthIn(max = 160.dp).padding(start = 8.dp).alpha(DISABLED_ALPHA),
                        textAlign = TextAlign.End,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                },
            )
        }
    }
}
