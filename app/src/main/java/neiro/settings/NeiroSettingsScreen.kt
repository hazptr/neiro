package neiro.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import eu.kanade.presentation.more.settings.Preference
import eu.kanade.presentation.more.settings.screen.SearchableSettings
import kotlinx.serialization.Serializable
import mihon.app.di.appGraph
import mihon.core.metro.metroGraph
import mihon.core.navigation.LocalNavigator
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.roundedfilled.MusicNote
import mihon.presentation.core.util.isTabletUi
import neiro.chapters.QuickChipsSheet
import neiro.chapters.quickChipsSummary
import neiro.chapters.rememberQuickChipChoice
import neiro.home.HomeGraph
import neiro.home.HomeTabs
import neiro.home.TabBarSize
import neiro.home.TabsDialog
import neiro.library.LibraryViews
import neiro.library.rememberViewUnlocker
import neiro.thumbnails.ChapterThumbnailsGraph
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
        val home = remember { context.metroGraph<HomeGraph>().homePreferences }
        val reader = remember { context.appGraph.readerPreferences }
        val downloads = remember { context.appGraph.downloadPreferences }
        val thumbnails = remember { context.metroGraph<ChapterThumbnailsGraph>().chapterThumbnailPreferences }
        val floatingPreference by home.floatingNavBar.collectAsState()
        // Tablets keep Mihon's rail, so the bar's own settings do nothing there
        val floating = floatingPreference && !isTabletUi()
        val swipe by home.swipeTabs.collectAsState()
        val order by home.tabOrder.collectAsState()
        val hidden by home.hiddenTabs.collectAsState()
        val classicBrowse by home.classicBrowse.collectAsState()
        val classicLibrary by home.classicLibrary.collectAsState()
        val music by reader.bgmEnabled.collectAsState()
        val unlocker = rememberViewUnlocker()
        var showTabs by remember { mutableStateOf(false) }
        if (showTabs) TabsDialog(home) { showTabs = false }
        var showQuickChips by remember { mutableStateOf(false) }
        if (showQuickChips) QuickChipsSheet { showQuickChips = false }
        val quickChips = quickChipsSummary(rememberQuickChipChoice())
        val shownTabs = HomeTabs.arrange(HomeTabs.all, HomeTabs.parseOrder(order), hidden, null)
            .map { stringResource(HomeTabs.title(it)) }
        return listOf(
            Preference.PreferenceGroup(
                title = stringResource(MR.strings.neiro_tabs),
                preferenceItems = listOf(
                    Preference.PreferenceItem.TextPreference(
                        title = stringResource(MR.strings.neiro_tabs_shown),
                        subtitle = shownTabs.joinToString(),
                        visible = floating || swipe,
                        onClick = { showTabs = true },
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        preference = home.swipeTabs,
                        title = stringResource(MR.strings.neiro_swipe_tabs),
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        preference = home.floatingNavBar,
                        title = stringResource(MR.strings.neiro_floating_nav_bar),
                    ),
                    Preference.PreferenceItem.ListPreference(
                        preference = home.tabBarSize,
                        entries = mapOf(
                            TabBarSize.DEFAULT to stringResource(MR.strings.label_default),
                            TabBarSize.LARGE to stringResource(MR.strings.neiro_tab_bar_size_large),
                        ),
                        title = stringResource(MR.strings.neiro_tab_bar_size),
                        visible = floating,
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        preference = home.tabBarLabels,
                        title = stringResource(MR.strings.neiro_tab_bar_labels),
                        visible = floating,
                    ),
                ),
            ),
            Preference.PreferenceGroup(
                title = stringResource(MR.strings.label_library),
                preferenceItems = listOf(
                    Preference.PreferenceItem.SwitchPreference(
                        preference = home.classicLibrary,
                        title = stringResource(MR.strings.neiro_classic_library),
                    ),
                    // Tablets have the field at the top of the library already
                    Preference.PreferenceItem.ListPreference(
                        preference = home.librarySearchTop,
                        entries = mapOf(
                            false to stringResource(MR.strings.neiro_position_bottom),
                            true to stringResource(MR.strings.neiro_position_top),
                        ),
                        title = stringResource(MR.strings.neiro_library_search_bar),
                        visible = !classicLibrary && !isTabletUi(),
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        preference = home.libraryContinue,
                        title = stringResource(MR.strings.neiro_library_continue_button),
                        visible = !classicLibrary,
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        preference = if (classicLibrary) home.classicSwipeCategories else home.librarySwipeViews,
                        title = stringResource(MR.strings.neiro_swipe_categories),
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        preference = home.libraryAllTile,
                        title = stringResource(MR.strings.neiro_library_show_all),
                        visible = !classicLibrary,
                        onValueChanged = {
                            LibraryViews.instance.setTile(LibraryViews.ALL_ID, it)
                            true
                        },
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        preference = home.libraryDefaultTile,
                        title = stringResource(MR.strings.neiro_library_show_default),
                        visible = !classicLibrary,
                        onValueChanged = {
                            LibraryViews.instance.setTile(0L, it)
                            true
                        },
                    ),
                    Preference.PreferenceItem.TextPreference(
                        title = stringResource(MR.strings.neiro_view_reveal),
                        visible = !classicLibrary,
                        onClick = unlocker::revealFromSettings,
                    ),
                ),
            ),
            Preference.PreferenceGroup(
                title = stringResource(MR.strings.neiro_settings_chapters),
                preferenceItems = listOf(
                    Preference.PreferenceItem.TextPreference(
                        title = stringResource(MR.strings.neiro_quick_chips),
                        subtitle = quickChips,
                        onClick = { showQuickChips = true },
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        preference = thumbnails.shownByDefault,
                        title = stringResource(MR.strings.show_chapter_thumbnail),
                    ),
                ) + neiro.uploads.chapterUploadsPreferenceItems(),
            ),
            Preference.PreferenceGroup(
                title = stringResource(MR.strings.browse),
                preferenceItems = listOf(
                    Preference.PreferenceItem.SwitchPreference(
                        preference = home.classicBrowse,
                        title = stringResource(MR.strings.neiro_classic_browse),
                    ),
                    // Classic Browse has no search box of Neiro's
                    neiro.browse.liveTitleSearchPreference(visible = !classicBrowse),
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
                        preference = reader.bgmLoop,
                        title = stringResource(MR.strings.pref_bgm_loop),
                        visible = music,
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
