package neiro.navigation

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import mihon.core.navigation.TwoPaneSettingsScene
import neiro.browse.MigrateSourcesRoute
import neiro.browse.MigrateSourcesScreen
import neiro.browse.SearchAllRoute
import neiro.browse.SearchAllScreen
import neiro.explorer.DownloadsExplorerRoute
import neiro.explorer.DownloadsExplorerScreen
import neiro.explorer.ExplorerSeriesRoute
import neiro.explorer.ExplorerSeriesScreen
import neiro.gestures.GesturesScreen
import neiro.settings.AppearanceScreen
import neiro.settings.MarkNewSettingsSeen
import neiro.settings.NeiroSettingsScreen
import neiro.settings.SettingsPage
import neiro.setup.RestoreFromRoute
import neiro.setup.RestoreFromScreen
import neiro.track.MangaBakaQuestionRoute
import neiro.track.MangaBakaQuestionScreen
import neiro.track.TrackAutomaticallyRoute
import neiro.track.TrackPageRoute
import neiro.track.TrackPageScreen
import neiro.track.TrackingQuestionsRoute
import neiro.track.TrackingQuestionsScreen
import neiro.updates.LibraryUpdatesRoute
import neiro.updates.LibraryUpdatesScreen
import neiro.updates.UpdateHistoryRoute
import neiro.updates.UpdateHistoryScreen
import neiro.updates.UpdateRunRoute
import neiro.updates.UpdateRunScreen
import neiro.uploads.GroupListRoute
import neiro.uploads.GroupListScreen

/** Neiro's own screens, added to Mihon's navigation graph next to its `appEntries()`. */
fun EntryProviderScope<NavKey>.neiroEntries() {
    entry<MigrateSourcesRoute> {
        MigrateSourcesScreen()
    }
    entry<SearchAllRoute> { route ->
        SearchAllScreen(route.query)
    }
    entry<NeiroSettingsScreen> {
        MarkNewSettingsSeen(SettingsPage.NEIRO)
        NeiroSettingsScreen.Content()
    }
    entry<AppearanceScreen> {
        MarkNewSettingsSeen(SettingsPage.APPEARANCE)
        AppearanceScreen.Content()
    }
    entry<GesturesScreen> {
        GesturesScreen.Content()
    }
    entry<GroupListRoute> { route ->
        GroupListScreen(route.list)
    }
    entry<DownloadsExplorerRoute> { route ->
        DownloadsExplorerScreen(route)
    }
    entry<ExplorerSeriesRoute> { route ->
        ExplorerSeriesScreen(route)
    }
    entry<RestoreFromRoute> { route ->
        RestoreFromScreen(route.withOptions)
    }
    entry<LibraryUpdatesRoute> {
        LibraryUpdatesScreen()
    }
    entry<TrackingQuestionsRoute>(metadata = TwoPaneSettingsScene.fullScreen()) {
        TrackingQuestionsScreen()
    }
    entry<TrackPageRoute>(metadata = TwoPaneSettingsScene.fullScreen()) {
        TrackPageScreen(it)
    }
    entry<MangaBakaQuestionRoute>(metadata = TwoPaneSettingsScene.fullScreen()) {
        MangaBakaQuestionScreen()
    }
    entry<TrackAutomaticallyRoute>(metadata = TwoPaneSettingsScene.fullScreen()) {
        TrackingQuestionsScreen(isAgain = true)
    }
    entry<UpdateHistoryRoute> {
        UpdateHistoryScreen()
    }
    entry<UpdateRunRoute> { route ->
        UpdateRunScreen(route)
    }
}
