package neiro.related

import androidx.compose.runtime.Composable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.CreationExtras
import eu.kanade.presentation.components.AppBar
import eu.kanade.tachiyomi.ui.manga.MangaViewModel
import mihon.core.navigation.LocalNavigator
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.LibraryBooks
import mihon.icons.materialsymbols.rounded.Storage
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import kotlin.reflect.KClass

/** Neiro's entries in the series page's menu. */
@Composable
internal fun neiroMangaOverflowActions(success: MangaViewModel.State.Success): List<AppBar.OverflowAction> {
    val sheet = rememberRelatedTitlesSheet(success.manga.id)
    val navigator = LocalNavigator.current

    return listOfNotNull(
        AppBar.OverflowAction(
            title = stringResource(MR.strings.action_related_titles),
            icon = MaterialSymbols.Rounded.LibraryBooks,
            onClick = sheet::open,
        ).takeIf { RelatedTitlesSupport.capabilities(success.source).any },
        AppBar.OverflowAction(
            title = stringResource(MR.strings.neiro_explorer_manage),
            icon = MaterialSymbols.Rounded.Storage,
            onClick = { navigator.push(neiro.explorer.DownloadsExplorerRoute(success.manga.id)) },
        ).takeIf { success.manga.favorite },
    )
}

/** Hands back the series screen's existing ViewModel; never creates one. */
internal object ExistingOnly : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: KClass<T>, extras: CreationExtras): T =
        throw IllegalStateException("No ${modelClass.simpleName} in this screen")
}
