package neiro.explorer

import androidx.compose.runtime.Composable
import eu.kanade.presentation.components.AppBar
import mihon.core.navigation.Navigator
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Storage
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreenAction

/** Opens Manage downloads from the Download queue's menu. */
@Composable
fun manageDownloads(navigator: Navigator) = AppBar.OverflowAction(
    title = stringResource(MR.strings.neiro_explorer_manage),
    icon = MaterialSymbols.Rounded.Storage,
    onClick = { navigator.push(DownloadsExplorerRoute()) },
)

/** As [manageDownloads], under an empty queue. */
fun manageDownloadsWhenEmpty(navigator: Navigator) = EmptyScreenAction(
    stringRes = MR.strings.neiro_explorer_manage,
    icon = MaterialSymbols.Rounded.Storage,
    onClick = { navigator.push(DownloadsExplorerRoute()) },
)
