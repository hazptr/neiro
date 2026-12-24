package neiro.browse

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import eu.kanade.presentation.more.settings.screen.browse.components.ExtensionStoreCreateDialog
import eu.kanade.tachiyomi.extension.ExtensionManager
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mihon.core.metro.metroGraph
import mihon.domain.extension.interactor.AddExtensionStore
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Add
import mihon.icons.materialsymbols.rounded.Extension
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/** Neiro's own store. It isn't asked before the user adds it. */
private const val NEIRO_STORE = "https://raw.githubusercontent.com/hazptr/neiro-extensions/repo/index.min.json"

@ContributesTo(AppScope::class)
interface AddStoreGraph {
    val addExtensionStore: AddExtensionStore
    val extensionManager: ExtensionManager
}

/** Adding a store: [error] is why the last one couldn't be. */
private class AddStore(private val graph: AddStoreGraph) {
    var isAdding by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    /** Whether the store at [url] was added; its extensions are there then. */
    suspend fun add(url: String): Boolean {
        isAdding = true
        error = null
        // The row leaves the list as soon as the store is in it, before its extensions are.
        val result = withContext(NonCancellable) {
            graph.addExtensionStore(url).onSuccess { graph.extensionManager.findAvailableExtensions() }
        }
        error = result.exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName }
        isAdding = false
        return result.isSuccess
    }
}

@Composable
private fun rememberAddStore(): AddStore {
    val context = LocalContext.current
    return remember { AddStore(context.metroGraph<AddStoreGraph>()) }
}

/** The ways to a store, while there is none. */
internal fun LazyListScope.storeRows() {
    item(key = "neiro-store") {
        val add = rememberAddStore()
        val scope = rememberCoroutineScope()
        val onAdd: () -> Unit = { if (!add.isAdding) scope.launch { val _ = add.add(NEIRO_STORE) } }
        BrowseListRow(
            title = AnnotatedString(stringResource(MR.strings.neiro_store)),
            onClick = onAdd,
            icon = { RowIcon(MaterialSymbols.Rounded.Extension) },
            subtitle = {
                if (add.error != null) {
                    SubtitleText(stringResource(MR.strings.neiro_store_unreachable), MaterialTheme.colorScheme.error)
                }
            },
            trailing = {
                RowButton(
                    text = stringResource(
                        when {
                            add.isAdding -> MR.strings.neiro_store_adding
                            add.error != null -> MR.strings.action_retry
                            else -> MR.strings.action_add
                        },
                    ),
                    onClick = onAdd,
                    enabled = !add.isAdding,
                )
            },
        )
    }
    item(key = "add-store") {
        var adding by rememberSaveable { mutableStateOf(false) }
        BrowseListRow(
            title = AnnotatedString(stringResource(MR.strings.neiro_browse_add_store)),
            onClick = { adding = true },
            icon = { RowIcon(MaterialSymbols.Rounded.Add) },
        )
        if (adding) AddStoreDialog(onDismissRequest = { adding = false })
    }
}

@Composable
private fun RowIcon(icon: ImageVector) =
    Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)

/** Mihon's dialog for a store's address, wherever a store is missing. */
@Composable
internal fun AddStoreDialog(onDismissRequest: () -> Unit) {
    val add = rememberAddStore()
    val scope = rememberCoroutineScope()
    ExtensionStoreCreateDialog(
        onDismissRequest = onDismissRequest,
        onCreate = { url -> scope.launch { if (add.add(url)) onDismissRequest() } },
        storeIndexUrls = emptySet(),
        processing = add.isAdding,
        errorMessage = add.error,
    )
}
