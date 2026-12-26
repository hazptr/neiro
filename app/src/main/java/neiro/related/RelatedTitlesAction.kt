package neiro.related

import androidx.compose.runtime.Composable
import eu.kanade.presentation.components.AppBar
import eu.kanade.tachiyomi.ui.manga.MangaViewModel
import mihon.core.navigation.LocalNavigator
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.LibraryBooks
import mihon.icons.materialsymbols.rounded.Storage
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/** Neiro's entries in the series page's menu, without related series where the page [hasRelated] itself. */
@Composable
internal fun neiroMangaOverflowActions(
    success: MangaViewModel.State.Success,
    hasRelated: Boolean,
): List<AppBar.OverflowAction> {
    val sheet = rememberRelatedTitlesSheet(success.manga.id)
    val navigator = LocalNavigator.current

    return listOfNotNull(
        AppBar.OverflowAction(
            title = stringResource(MR.strings.action_related_titles),
            icon = MaterialSymbols.Rounded.LibraryBooks,
            onClick = sheet::open,
        ).takeIf { !hasRelated && RelatedTitlesSupport.capabilities(success.source).any },
        AppBar.OverflowAction(
            title = stringResource(MR.strings.neiro_explorer_manage),
            icon = MaterialSymbols.Rounded.Storage,
            onClick = { navigator.push(neiro.explorer.DownloadsExplorerRoute(success.manga.id)) },
        ).takeIf { success.manga.favorite },
    )
}
