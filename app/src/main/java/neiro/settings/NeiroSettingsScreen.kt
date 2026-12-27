package neiro.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.kanade.presentation.more.settings.Preference
import eu.kanade.presentation.more.settings.screen.SearchableSettings
import kotlinx.serialization.Serializable
import mihon.app.di.appGraph
import mihon.core.metro.metroGraph
import mihon.core.navigation.LocalNavigator
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.roundedfilled.MusicNote
import neiro.discover.DiscoverGraph
import neiro.gestures.GesturesScreen
import neiro.home.HomeGraph
import neiro.home.HomePreferences
import neiro.home.HomeTabs
import neiro.home.OpensOn
import neiro.home.SideCategories
import neiro.home.TabBarSize
import neiro.home.TabsDialog
import neiro.home.TakeBackDialog
import neiro.library.LibraryViews
import neiro.library.SeriesKey
import neiro.library.rememberViewUnlocker
import neiro.look.Widths
import neiro.look.isWide
import neiro.look.windowWidth
import neiro.setup.notificationsPreference
import neiro.story.ChapterOrderPreferences
import neiro.thumbnails.ChapterThumbnailsGraph
import neiro.track.AutoTracking
import neiro.track.StartTracking
import neiro.track.hasTracker
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState

/** Every Neiro setting on one screen, reached from the top of Settings. */
@Serializable
data object NeiroSettingsScreen : SearchableSettings {

    /** The entry's icon in the Settings list. */
    val icon: ImageVector get() = MaterialSymbols.RoundedFilled.MusicNote

    @ReadOnlyComposable
    @Composable
    override fun getTitleRes() = MR.strings.neiro_settings

    @Composable
    override fun getPreferences(): List<Preference> {
        val context = LocalContext.current
        val navigator = LocalNavigator.current
        val home = HomePreferences.instance
        val homeData = remember { context.metroGraph<HomeGraph>().homeData }
        val reader = remember { context.appGraph.readerPreferences }
        val downloads = remember { context.appGraph.downloadPreferences }
        val thumbnails = remember { context.metroGraph<ChapterThumbnailsGraph>().chapterThumbnailPreferences }
        val trackerManager = remember { context.appGraph.trackerManager }
        val tabs by home.tabs.collectAsState()
        val unlocker = rememberViewUnlocker()
        var showTabs by remember { mutableStateOf(false) }
        if (showTabs) TabsDialog(home) { showTabs = false }
        val hiddenSeries by remember { homeData.hidden }.collectAsStateWithLifecycle(emptyList())
        var showHiddenSeries by remember { mutableStateOf(false) }
        if (showHiddenSeries && hiddenSeries.isNotEmpty()) {
            TakeBackDialog(
                title = stringResource(MR.strings.neiro_home_hidden),
                names = hiddenSeries.associate { it.id to it.title },
                action = stringResource(MR.strings.neiro_home_show),
                onTakeBack = { id ->
                    hiddenSeries.find { it.id == id }
                        ?.let { homeData.setHidden(SeriesKey.of(it), hidden = false) }
                },
                onDismissRequest = { showHiddenSeries = false },
            )
        }
        val notInterested = remember { context.metroGraph<DiscoverGraph>().notInterested }
        val notForMe by remember { notInterested.titles }.collectAsStateWithLifecycle(emptySet())
        var showNotForMe by remember { mutableStateOf(false) }
        if (showNotForMe && notForMe.isNotEmpty()) {
            TakeBackDialog(
                title = stringResource(MR.strings.neiro_try_next_not_for_me),
                names = notForMe.sortedBy { it.lowercase() }.associateWith { it },
                action = stringResource(MR.strings.neiro_action_undo),
                onTakeBack = notInterested::remove,
                onDismissRequest = { showNotForMe = false },
            )
        }
        val shownTabs = HomeTabs.parse(tabs).map { stringResource(HomeTabs.title(it)) }
        val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
        val isAtSide = home.tabsAtSide.collectAsState().value && isWide()
        val chaptersFromPlace by ChapterOrderPreferences.instance.byDefault.collectAsState()
        return listOf(
            notificationsPreference(),
            Preference.PreferenceItem.TextPreference(
                title = stringResource(MR.strings.neiro_gestures),
                onClick = { navigator.push(GesturesScreen) },
            ),
            Preference.PreferenceGroup(
                title = stringResource(MR.strings.neiro_tabs),
                preferenceItems = listOf(
                    Preference.PreferenceItem.TextPreference(
                        title = stringResource(MR.strings.neiro_tabs_shown),
                        subtitle = shownTabs.joinToString(),
                        onClick = { showTabs = true },
                    ),
                    Preference.PreferenceItem.ListPreference(
                        preference = home.opensOn,
                        entries = OpensOn.entries.associateWith { stringResource(it.title) },
                        title = stringResource(MR.strings.neiro_opens_on),
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        preference = home.swipeTabs,
                        title = stringResource(MR.strings.neiro_swipe_tabs),
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        preference = home.hideBars,
                        title = stringResource(MR.strings.neiro_hide_bars),
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        preference = home.tabsAtSide,
                        title = stringResource(MR.strings.neiro_tabs_at_side),
                        visible = isWide(),
                    ),
                    Preference.PreferenceItem.ListPreference(
                        preference = home.seriesAtEnd,
                        visible = isWide(),
                        entries = mapOf(
                            isRtl to stringResource(MR.strings.nav_zone_left),
                            !isRtl to stringResource(MR.strings.nav_zone_right),
                        ),
                        title = stringResource(MR.strings.neiro_series_side),
                    ),
                    Preference.PreferenceItem.ListPreference(
                        preference = home.sideCategories,
                        visible = isAtSide,
                        entries = SideCategories.entries.associateWith { stringResource(it.title) },
                        title = stringResource(MR.strings.neiro_side_categories),
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        preference = home.seriesBeside,
                        title = stringResource(MR.strings.neiro_series_beside),
                        visible = windowWidth() >= Widths.BESIDE,
                    ),
                    Preference.PreferenceItem.ListPreference(
                        preference = home.tabBarSize,
                        visible = !isAtSide,
                        entries = mapOf(
                            TabBarSize.DEFAULT to stringResource(MR.strings.label_default),
                            TabBarSize.LARGE to stringResource(MR.strings.neiro_tab_bar_size_large),
                        ),
                        title = stringResource(MR.strings.neiro_tab_bar_size),
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        preference = home.tabBarLabels,
                        visible = !isAtSide,
                        title = stringResource(MR.strings.neiro_tab_bar_labels),
                    ),
                ),
            ),
            Preference.PreferenceGroup(
                title = stringResource(MR.strings.neiro_home),
                preferenceItems = listOf(
                    Preference.PreferenceItem.SwitchPreference(
                        preference = home.homeAdult,
                        title = stringResource(MR.strings.neiro_home_adult),
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        preference = home.loadAhead,
                        title = stringResource(MR.strings.neiro_home_load_ahead),
                    ),
                    Preference.PreferenceItem.TextPreference(
                        title = stringResource(MR.strings.neiro_home_hidden),
                        subtitle = hiddenSeries.joinToString { it.title },
                        visible = hiddenSeries.isNotEmpty(),
                        onClick = { showHiddenSeries = true },
                    ),
                    Preference.PreferenceItem.TextPreference(
                        title = stringResource(MR.strings.neiro_try_next_not_for_me),
                        subtitle = notForMe.sortedBy { it.lowercase() }.joinToString(),
                        visible = notForMe.isNotEmpty(),
                        onClick = { showNotForMe = true },
                    ),
                ),
            ),
            Preference.PreferenceGroup(
                title = stringResource(MR.strings.label_library),
                preferenceItems = listOf(
                    Preference.PreferenceItem.ListPreference(
                        preference = home.libraryCoverToPage,
                        entries = mapOf(
                            false to stringResource(MR.strings.neiro_cover_in_place),
                            true to stringResource(MR.strings.neiro_live_series_page),
                        ),
                        title = stringResource(MR.strings.neiro_cover_opens),
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        preference = home.librarySwipeViews,
                        title = stringResource(MR.strings.neiro_swipe_categories),
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        preference = home.libraryAllTile,
                        title = stringResource(MR.strings.neiro_library_show_all),
                        onValueChanged = {
                            LibraryViews.instance.setTile(LibraryViews.ALL_ID, it)
                            true
                        },
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        preference = home.libraryDefaultTile,
                        title = stringResource(MR.strings.neiro_library_show_default),
                        onValueChanged = {
                            LibraryViews.instance.setTile(0L, it)
                            true
                        },
                    ),
                    Preference.PreferenceItem.TextPreference(
                        title = stringResource(MR.strings.neiro_view_reveal),
                        onClick = { unlocker.showHidden(true, shown = MR.strings.neiro_views_revealed) },
                    ),
                ),
            ),
            Preference.PreferenceGroup(
                title = stringResource(MR.strings.neiro_settings_chapters),
                preferenceItems = listOf(
                    Preference.PreferenceItem.SwitchPreference(
                        preference = ChapterOrderPreferences.instance.byDefault,
                        title = stringResource(MR.strings.neiro_story_from_place_default),
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        preference = ChapterOrderPreferences.instance.foldRead,
                        title = stringResource(MR.strings.neiro_story_fold_read),
                        visible = chaptersFromPlace,
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        preference = thumbnails.shownByDefault,
                        title = stringResource(MR.strings.show_chapter_thumbnail),
                    ),
                ) + neiro.uploads.chapterUploadsPreferenceItems(),
            ),
            Preference.PreferenceGroup(
                title = stringResource(MR.strings.pref_category_tracking),
                visible = hasTracker(trackerManager),
                preferenceItems = listOf(
                    Preference.PreferenceItem.ListPreference(
                        preference = AutoTracking.instance.start,
                        entries = StartTracking.entries.associateWith { stringResource(it.title) },
                        title = stringResource(MR.strings.neiro_start_tracking),
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        preference = AutoTracking.instance.matchOthers,
                        title = stringResource(MR.strings.neiro_match_trackers),
                        subtitle = trackerManager.mangaBaka.name,
                    ),
                ),
            ),
            Preference.PreferenceGroup(
                title = stringResource(MR.strings.browse),
                preferenceItems = listOf(
                    neiro.browse.liveTitleSearchPreference(),
                    neiro.extension.autoUpdatePreference(),
                ),
            ),
            Preference.PreferenceGroup(
                title = stringResource(MR.strings.neiro_settings_music),
                preferenceItems = listOf(
                    Preference.PreferenceItem.SwitchPreference(
                        preference = reader.bgmEnabled,
                        title = stringResource(MR.strings.pref_bgm_enabled),
                        subtitle = stringResource(MR.strings.pref_bgm_enabled_summary),
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        preference = downloads.downloadBgm,
                        title = stringResource(MR.strings.pref_download_bgm),
                        subtitle = stringResource(MR.strings.pref_download_bgm_summary),
                    ),
                ),
            ),
            Preference.PreferenceGroup(
                title = stringResource(MR.strings.pref_category_downloads),
                preferenceItems = listOf(
                    Preference.PreferenceItem.TextPreference(
                        title = stringResource(MR.strings.neiro_explorer_manage),
                        onClick = { navigator.push(neiro.explorer.DownloadsExplorerRoute()) },
                    ),
                ),
            ),
        )
    }
}
