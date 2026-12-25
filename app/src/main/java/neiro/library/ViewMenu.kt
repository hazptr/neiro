package neiro.library

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metrox.viewmodel.metroViewModel
import eu.kanade.presentation.category.components.CategoryDeleteDialog
import eu.kanade.presentation.category.components.CategoryRenameDialog
import eu.kanade.presentation.category.visualName
import eu.kanade.presentation.components.CheckMenuItem
import eu.kanade.presentation.components.DropdownMenu
import eu.kanade.presentation.components.DropdownMenuItem
import eu.kanade.presentation.components.RadioMenuItem
import eu.kanade.tachiyomi.data.library.LibraryUpdateWorker
import eu.kanade.tachiyomi.ui.library.LibraryViewModel
import eu.kanade.tachiyomi.util.system.toast
import eu.kanade.tachiyomi.util.system.workManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import mihon.core.metro.AppCoroutineScope
import mihon.core.metro.metroGraph
import mihon.core.navigation.LocalNavigator
import mihon.core.navigation.MangaRoute
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Delete
import mihon.icons.materialsymbols.rounded.Edit
import mihon.icons.materialsymbols.rounded.Lock
import mihon.icons.materialsymbols.rounded.Refresh
import mihon.icons.materialsymbols.rounded.Shuffle
import mihon.icons.materialsymbols.roundedfilled.VisibilityOff
import tachiyomi.domain.category.interactor.DeleteCategory
import tachiyomi.domain.category.interactor.GetCategories
import tachiyomi.domain.category.interactor.RenameCategory
import tachiyomi.domain.category.model.Category
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/** Where a view's menu hangs: a view shows as its tile and as its subviews' All pill at once, and in the
 * sheet of all, each with its own menu. At the side it says the whole name, which may be cut there. */
internal enum class ViewMenuPlace { Tile, Pill, Sheet, Side }

/** The view whose menu is open and where, and the dialog its menu opened, for the tiles and pills of one switcher. */
@Stable
internal class ViewMenuHost {
    var menuFor by mutableStateOf<Long?>(null)
        private set
    var menuAt by mutableStateOf<ViewMenuPlace?>(null)
        private set
    var dialog by mutableStateOf<ViewDialog?>(null)
    internal var changeLock: (view: Category, name: String, lock: ViewLock?) -> Unit = { _, _, _ -> }

    fun open(view: Category, place: ViewMenuPlace) {
        menuFor = view.id
        menuAt = place
    }

    fun isOpen(view: Category, place: ViewMenuPlace): Boolean = menuFor == view.id && menuAt == place

    fun close() {
        menuFor = null
        menuAt = null
    }
}

internal sealed interface ViewDialog {
    val view: Category

    data class Rename(override val view: Category) : ViewDialog
    data class Delete(override val view: Category) : ViewDialog
}

/** A [ViewMenuHost], with the dialogs its menus open. */
@Composable
internal fun rememberViewMenu(): ViewMenuHost {
    val host = remember { ViewMenuHost() }
    val context = LocalContext.current
    val graph = remember { context.metroGraph<ViewMenuGraph>() }
    // The switcher's, so the device-lock prompt outlives the menu that asked for it
    val unlocker = rememberViewUnlocker()
    host.changeLock = unlocker::change
    val locks by remember { graph.viewLocks.state }.collectAsStateWithLifecycle(graph.viewLocks.current)
    // A view that locks again takes its menu and dialogs with it
    LaunchedEffect(locks, host.menuFor, host.dialog) {
        host.menuFor?.takeIf(locks::isClosed)?.let { host.close() }
        host.dialog?.takeIf { locks.isClosed(it.view.id) }?.let { host.dialog = null }
    }
    when (val dialog = host.dialog) {
        is ViewDialog.Rename -> {
            val categories by remember { graph.getCategories.subscribe() }.collectAsStateWithLifecycle(emptyList())
            CategoryRenameDialog(
                onDismissRequest = { host.dialog = null },
                onRename = { name -> graph.appScope.launch { graph.renameCategory.await(dialog.view, name) } },
                categories = categories.map { it.name },
                category = dialog.view.name,
            )
        }
        is ViewDialog.Delete -> CategoryDeleteDialog(
            onDismissRequest = { host.dialog = null },
            onDelete = {
                graph.appScope.launch {
                    graph.viewLocks.carryLock(dialog.view.id)
                    graph.deleteCategory.await(dialog.view.id)
                }
            },
            category = dialog.view.visualName,
        )
        null -> Unit
    }
    return host
}

/**
 * [view]'s menu at [place], anchored there, while [host] has it open there: update it, or a random series of it; Library
 * updates (not for All, whose update is the whole library), Mihon's Global update categories for the view; Rename and
 * Delete for a user category.
 */
@Composable
internal fun ViewMenu(host: ViewMenuHost, view: Category, place: ViewMenuPlace) {
    if (!host.isOpen(view, place)) return
    val context = LocalContext.current
    val graph = remember { context.metroGraph<ViewMenuGraph>() }
    val close = host::close
    DropdownMenu(expanded = true, onDismissRequest = close) {
        if (place == ViewMenuPlace.Side) {
            Text(
                text = viewName(view),
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                style = MaterialTheme.typography.titleSmall,
            )
        }
        ViewActions(view, close)
        HorizontalDivider(Modifier.padding(vertical = 4.dp))
        if (view.id != LibraryViews.ALL_ID) {
            Text(
                text = stringResource(MR.strings.neiro_view_updates),
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val setting = LibraryViewUpdate.setting(view.id, graph.libraryPreferences)
            val options = listOf(
                LibraryViewUpdate.Setting.Default to stringResource(MR.strings.label_default),
                LibraryViewUpdate.Setting.Include to stringResource(MR.strings.neiro_view_updates_include),
                LibraryViewUpdate.Setting.Exclude to stringResource(MR.strings.neiro_view_updates_exclude),
            )
            options.forEach { (option, label) ->
                RadioMenuItem(
                    text = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    isChecked = setting == option,
                ) {
                    close()
                    LibraryViewUpdate.set(view.id, option, graph.libraryPreferences)
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
        }
        if (view.isSystemCategory || view.id == LibraryViews.ALL_ID) {
            val hidden = view.id in LibraryViews.instance.withoutTileNow
            CheckMenuItem(
                text = { Text(stringResource(MR.strings.neiro_view_hide)) },
                checked = hidden,
                onCheckedChange = {
                    close()
                    LibraryViews.instance.setTile(view.id, shown = hidden)
                    if (!hidden) context.toast(MR.strings.neiro_view_hidden_where)
                },
                leadingIcon = { MenuIcon(MaterialSymbols.RoundedFilled.VisibilityOff) },
            )
        } else {
            LockItems(view, close, host.changeLock)
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            DropdownMenuItem(
                text = { Text(stringResource(MR.strings.neiro_view_rename)) },
                icon = MaterialSymbols.Rounded.Edit,
                onClick = {
                    close()
                    host.dialog = ViewDialog.Rename(view)
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(MR.strings.action_delete)) },
                icon = MaterialSymbols.Rounded.Delete,
                onClick = {
                    close()
                    host.dialog = ViewDialog.Delete(view)
                },
            )
        }
    }
}

/** What can be done with [view]'s series: update them, or open one at random, of those a search or filter leaves. */
@Composable
private fun ViewActions(view: Category, close: () -> Unit) {
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    val library = metroViewModel<LibraryViewModel>()
    val category = LibraryViews.updateCategory(view)
    DropdownMenuItem(
        text = {
            val label = if (category == null) MR.strings.action_update_library else MR.strings.action_update_category
            Text(stringResource(label))
        },
        icon = MaterialSymbols.Rounded.Refresh,
        onClick = {
            close()
            library.viewModelScope.launch {
                val message = when {
                    !LibraryUpdateWorker.startNow(context.workManager, category) -> MR.strings.update_already_running
                    category == null -> MR.strings.updating_library
                    else -> MR.strings.updating_category
                }
                context.toast(message)
            }
        },
    )
    DropdownMenuItem(
        text = { Text(stringResource(MR.strings.action_open_random_manga)) },
        icon = MaterialSymbols.Rounded.Shuffle,
        onClick = {
            close()
            library.viewModelScope.launch {
                // From the tablet rail the library may not have been shown yet
                val state = library.state.first { !it.isLoading }
                val series = state.getItemsForCategoryId(view.id).randomOrNull()
                if (series == null) {
                    context.toast(MR.strings.information_no_entries_found)
                } else {
                    navigator.push(MangaRoute(series.id))
                }
            }
        },
    )
}

/**
 * [view]'s Lock and Hide, its own lock as they set it: Lock locks it or takes its lock off; Hide hides it, or leaves it
 * locked. Without a screen lock on the device they only say so.
 */
@Composable
private fun LockItems(
    view: Category,
    close: () -> Unit,
    changeLock: (view: Category, name: String, lock: ViewLock?) -> Unit,
) {
    val context = LocalContext.current
    val graph = remember { context.metroGraph<ViewMenuGraph>() }
    val locks by remember { graph.viewLocks.state }.collectAsStateWithLifecycle(graph.viewLocks.current)
    val own = locks.locks[view.id]
    val name = view.visualName
    fun set(lock: ViewLock?) {
        close()
        changeLock(view, name, lock)
    }
    CheckMenuItem(
        text = { Text(stringResource(MR.strings.neiro_view_lock)) },
        checked = own != null,
        onCheckedChange = { set(if (own != null) null else ViewLock.Locked) },
        leadingIcon = { MenuIcon(MaterialSymbols.Rounded.Lock) },
    )
    CheckMenuItem(
        text = { Text(stringResource(MR.strings.neiro_view_hide)) },
        checked = own == ViewLock.Hidden,
        onCheckedChange = { set(if (own == ViewLock.Hidden) ViewLock.Locked else ViewLock.Hidden) },
        leadingIcon = { MenuIcon(MaterialSymbols.RoundedFilled.VisibilityOff) },
    )
}

@Composable
private fun MenuIcon(icon: ImageVector) {
    Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(MenuDefaults.LeadingIconSize))
}

/**
 * The names a new or renamed category can't take: [shown], the categories listed, and those of the views closed now, so
 * a hidden view's name is refused with the same message as any other taken name.
 */
@Composable
fun takenCategoryNames(shown: List<String>): List<String> {
    val context = LocalContext.current
    val graph = remember { context.metroGraph<ViewMenuGraph>() }
    val all by remember {
        graph.getCategories.subscribe().map { categories ->
            categories.filterNot(Category::isSystemCategory).map { it.name }
        }
    }.collectAsStateWithLifecycle(emptyList())
    return remember(shown, all) { (shown + all).distinct() }
}

@ContributesTo(AppScope::class)
interface ViewMenuGraph {
    @AppCoroutineScope val appScope: CoroutineScope
    val getCategories: GetCategories
    val renameCategory: RenameCategory
    val deleteCategory: DeleteCategory
    val libraryPreferences: LibraryPreferences
    val viewLocks: ViewLocks
}
