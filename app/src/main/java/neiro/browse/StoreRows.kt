package neiro.browse

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.navigation3.runtime.result.LocalResultEventBus
import dev.icerock.moko.resources.StringResource
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import eu.kanade.presentation.more.settings.screen.browse.ExtensionStoreDialog
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.network.HttpException
import eu.kanade.tachiyomi.ui.home.TabEvent
import eu.kanade.tachiyomi.util.system.isOnline
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mihon.core.metro.metroGraph
import mihon.core.navigation.LocalNavigator
import mihon.domain.extension.interactor.AddExtensionStore
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Add
import mihon.icons.materialsymbols.rounded.Extension
import neiro.look.AlertDialog
import neiro.network.NetworkErrors
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.TextButton
import tachiyomi.presentation.core.i18n.stringResource

/** Neiro's own store. It isn't asked before the user adds it. */
private const val NEIRO_STORE = "https://raw.githubusercontent.com/hazptr/neiro-extensions/repo/index.min.json"

@ContributesTo(AppScope::class)
interface AddStoreGraph {
    val addExtensionStore: AddExtensionStore
    val extensionManager: ExtensionManager
}

/** Why a store couldn't be added: [error] is what asking for it ended with. */
internal fun storeProblem(error: Throwable, isOnline: Boolean): StringResource = when {
    !isOnline -> MR.strings.exception_offline

    // 403 and 429: it doesn't let this phone in, or not now
    NetworkErrors.isFromNetwork(error) ||
        (error is HttpException && (error.code >= 500 || error.code == 403 || error.code == 429)) ->
        MR.strings.neiro_store_unreachable

    else -> MR.strings.neiro_store_not_one
}

/** As typed or pasted, often without its beginning. */
internal fun storeAddress(typed: String): String = typed.trim().let { if ("://" in it) it else "https://$it" }

/** Adding a store: [error] is why the last one couldn't be. */
private class AddStore(private val graph: AddStoreGraph, private val isOnline: () -> Boolean) {
    var isAdding by mutableStateOf(false)
        private set
    var error by mutableStateOf<StringResource?>(null)
        private set

    /** Whether the store at [url] was added; its extensions are there then. */
    suspend fun add(url: String): Boolean {
        isAdding = true
        error = null
        // The row leaves the list as soon as the store is in it, before its extensions are.
        val result = withContext(NonCancellable) {
            graph.addExtensionStore(url).onSuccess { graph.extensionManager.findAvailableExtensions() }
        }
        error = result.exceptionOrNull()?.let { storeProblem(it, isOnline()) }
        isAdding = false
        return result.isSuccess
    }
}

@Composable
private fun rememberAddStore(): AddStore {
    val context = LocalContext.current
    return remember { AddStore(context.metroGraph<AddStoreGraph>(), context::isOnline) }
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

/** The dialog for a store's address, which a link may bring as [address]. [onAdded] is called once its store is there. */
@Composable
internal fun AddStoreDialog(
    onDismissRequest: () -> Unit,
    address: String = "",
    onAdded: () -> Unit = onDismissRequest,
) {
    val add = rememberAddStore()
    val scope = rememberCoroutineScope()
    val typed = rememberTextFieldState(address)
    val focus = remember { FocusRequester() }
    val canAdd = typed.text.isNotBlank() && !add.isAdding
    val onAdd: () -> Unit = {
        if (canAdd) scope.launch { if (add.add(storeAddress(typed.text.toString()))) onAdded() }
    }
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(stringResource(MR.strings.neiro_browse_add_store)) },
        text = {
            OutlinedTextField(
                state = typed,
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
                label = { Text(stringResource(MR.strings.neiro_store_address)) },
                supportingText = add.error?.let { { Text(stringResource(it)) } },
                isError = add.error != null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                onKeyboardAction = { onAdd() },
                lineLimits = TextFieldLineLimits.SingleLine,
            )
        },
        confirmButton = {
            TextButton(onClick = onAdd, enabled = canAdd) {
                Text(
                    stringResource(if (add.isAdding) MR.strings.neiro_store_adding else MR.strings.action_add),
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest) { Text(stringResource(MR.strings.action_cancel)) }
        },
    )
    // With a link there is nothing to type
    LaunchedEffect(Unit) { if (address.isEmpty()) focus.requestFocus() }
}

/** Browse opens with the sources to get, after a store came by its link. */
data object GetSourcesEvent

/**
 * Adding a store on the stores' page, in place of Mihon's two dialogs for it; false for its others. After one that
 * came by a link the sources to get are next.
 */
@Composable
fun addStoreDialog(dialog: ExtensionStoreDialog?, onDismissRequest: () -> Unit): Boolean {
    val navigator = LocalNavigator.current
    val resultEventBus = LocalResultEventBus.current
    when (dialog) {
        null, is ExtensionStoreDialog.Delete -> return false

        is ExtensionStoreDialog.Create -> AddStoreDialog(onDismissRequest)

        is ExtensionStoreDialog.Confirm -> key(dialog.url) {
            AddStoreDialog(onDismissRequest, dialog.url) {
                onDismissRequest()
                navigator.popToRoot()
                resultEventBus.sendResult<TabEvent>(result = TabEvent.Browse())
                resultEventBus.sendResult(GetSourcesEvent)
            }
        }
    }
    return true
}
