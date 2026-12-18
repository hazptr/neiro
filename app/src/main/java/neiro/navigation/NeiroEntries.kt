package neiro.navigation

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import neiro.browse.MigrateSourcesRoute
import neiro.browse.MigrateSourcesScreen
import neiro.browse.SearchAllRoute
import neiro.browse.SearchAllScreen
import neiro.settings.NeiroSettingsScreen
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
        NeiroSettingsScreen.Content()
    }
    entry<GroupListRoute> { route ->
        GroupListScreen(route.list)
    }
}
