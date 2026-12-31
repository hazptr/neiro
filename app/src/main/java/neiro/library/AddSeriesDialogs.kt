package neiro.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import eu.kanade.presentation.category.components.ChangeCategoryDialog
import eu.kanade.presentation.manga.DuplicateMangaDialog
import mihon.core.navigation.CategoryRoute
import mihon.core.navigation.LocalNavigator
import mihon.core.navigation.MangaRoute
import mihon.feature.migration.dialog.MigrateMangaDialog

/** What [add] asks; [onLeave] when another screen opens from it. */
@Composable
fun AddSeriesDialogs(add: AddSeries, onLeave: () -> Unit = {}) {
    val navigator = LocalNavigator.current
    val shown by add.dialog.collectAsStateWithLifecycle()
    val onDismissRequest = { add.show(null) }
    val open = { route: NavKey ->
        onDismissRequest()
        onLeave()
        navigator.push(route)
    }
    when (val dialog = shown) {
        is AddSeries.Dialog.Duplicates -> DuplicateMangaDialog(
            duplicates = dialog.duplicates,
            onDismissRequest = onDismissRequest,
            onConfirm = { add.add(dialog.manga) },
            onOpenManga = { open(MangaRoute(it.id)) },
            onMigrate = { add.show(AddSeries.Dialog.Migrate(dialog.manga, it)) },
        )

        is AddSeries.Dialog.Migrate -> MigrateMangaDialog(
            current = dialog.from,
            target = dialog.manga,
            onClickTitle = { open(MangaRoute(dialog.from.id)) },
            onDismissRequest = onDismissRequest,
        )

        is AddSeries.Dialog.Categories -> ChangeCategoryDialog(
            initialSelection = dialog.selection,
            onDismissRequest = onDismissRequest,
            onEditCategories = { open(CategoryRoute) },
            onConfirm = { include, _ -> add.addTo(dialog.manga, include) },
        )

        null -> {}
    }
}
