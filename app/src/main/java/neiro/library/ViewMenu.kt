package neiro.library

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import eu.kanade.presentation.category.components.CategoryDeleteDialog
import eu.kanade.presentation.category.components.CategoryRenameDialog
import eu.kanade.presentation.category.visualName
import eu.kanade.presentation.components.CheckMenuItem
import eu.kanade.presentation.components.DropdownMenu
import eu.kanade.presentation.components.DropdownMenuItem
import eu.kanade.presentation.components.NestedMenuItem
import eu.kanade.presentation.components.RadioMenuItem
import eu.kanade.presentation.manga.components.MangaCover
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mihon.core.metro.AppCoroutineScope
import mihon.core.metro.metroGraph
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Delete
import mihon.icons.materialsymbols.rounded.Edit
import mihon.icons.materialsymbols.rounded.Image
import mihon.icons.materialsymbols.rounded.Lock
import mihon.icons.materialsymbols.roundedfilled.VisibilityOff
import tachiyomi.domain.category.interactor.DeleteCategory
import tachiyomi.domain.category.interactor.GetCategories
import tachiyomi.domain.category.interactor.RenameCategory
import tachiyomi.domain.category.model.Category
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.manga.model.asMangaCover
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/** Where a view's menu hangs: a view shows as its tile and as its subviews' All pill at once, each with its own menu. */
internal enum class ViewMenuPlace { Tile, Pill }

/** The view whose menu is open and where, and the dialog its menu opened, for the tiles and pills of one switcher. */
@Stable
internal class ViewMenuHost {
    var menuFor by mutableStateOf<Long?>(null)
        private set
    var menuAt by mutableStateOf<ViewMenuPlace?>(null)
        private set
    var dialog by mutableStateOf<ViewDialog?>(null)
    internal var pickPicture: (Long) -> Unit = {}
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

    data class ChooseSeries(override val view: Category) : ViewDialog
    data class Rename(override val view: Category) : ViewDialog
    data class Delete(override val view: Category) : ViewDialog
}

/** A [ViewMenuHost], with the dialogs and the photo picker its menus open. */
@Composable
internal fun rememberViewMenu(): ViewMenuHost {
    val host = remember { ViewMenuHost() }
    val context = LocalContext.current
    val graph = remember { context.metroGraph<ViewMenuGraph>() }
    var pictureFor by rememberSaveable { mutableStateOf<Long?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        graph.viewLocks.pickerReturned(picked = uri != null)
        val viewId = pictureFor ?: return@rememberLauncherForActivityResult
        pictureFor = null
        if (uri == null) return@rememberLauncherForActivityResult
        graph.appScope.launch {
            if (!graph.viewImages.setPicture(context, viewId, uri)) {
                withContext(Dispatchers.Main) { context.toast(MR.strings.neiro_view_image_failed) }
            }
        }
    }
    // The switcher's, so the device-lock prompt outlives the menu that asked for it
    val unlocker = rememberViewUnlocker()
    host.changeLock = unlocker::change
    host.pickPicture = { viewId ->
        pictureFor = viewId
        graph.viewLocks.pickerLaunched()
        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
    val locks by remember { graph.viewLocks.state }.collectAsStateWithLifecycle(graph.viewLocks.current)
    // A view that locks again takes its menu and dialogs with it
    LaunchedEffect(locks, host.menuFor, host.dialog) {
        host.menuFor?.takeIf(locks::isClosed)?.let { host.close() }
        host.dialog?.takeIf { locks.isClosed(it.view.id) }?.let { host.dialog = null }
    }
    when (val dialog = host.dialog) {
        is ViewDialog.ChooseSeries -> ChooseSeriesDialog(
            view = dialog.view,
            onDismissRequest = { host.dialog = null },
        )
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
 * [view]'s menu at [place], anchored there, while [host] has it open there: Cover; Library updates (not for All, whose
 * update is the whole library), Mihon's Global update categories for the view; Rename and Delete for a user category.
 */
@Composable
internal fun ViewMenu(host: ViewMenuHost, view: Category, place: ViewMenuPlace) {
    if (!host.isOpen(view, place)) return
    val context = LocalContext.current
    val graph = remember { context.metroGraph<ViewMenuGraph>() }
    val looks by remember { context.metroGraph<LibraryMosaicsGraph>().libraryMosaics.looks }
        .collectAsStateWithLifecycle()
    val close = host::close
    DropdownMenu(expanded = true, onDismissRequest = close) {
        val image = looks.images[view.id]
        NestedMenuItem(
            text = { Text(stringResource(MR.strings.neiro_view_cover)) },
            icon = MaterialSymbols.Rounded.Image,
            children = { closeCover ->
                RadioMenuItem(
                    text = { Text(stringResource(MR.strings.neiro_view_cover_automatic)) },
                    isChecked = image == null,
                ) {
                    closeCover()
                    close()
                    graph.appScope.launch { graph.viewImages.setAutomatic(view.id) }
                }
                RadioMenuItem(
                    text = { Text(stringResource(MR.strings.neiro_view_cover_series)) },
                    isChecked = image is ViewImage.Series,
                ) {
                    closeCover()
                    close()
                    host.dialog = ViewDialog.ChooseSeries(view)
                }
                RadioMenuItem(
                    text = { Text(stringResource(MR.strings.neiro_view_cover_device)) },
                    isChecked = image is ViewImage.Picture,
                ) {
                    closeCover()
                    close()
                    host.pickPicture(view.id)
                }
            },
        )
        if (view.id != LibraryViews.ALL_ID) {
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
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
        }
        if (view.isSystemCategory || view.id == LibraryViews.ALL_ID) {
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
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
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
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

/** The covers of [view]'s series to pick its image from, by title. */
@Composable
private fun ChooseSeriesDialog(view: Category, onDismissRequest: () -> Unit) {
    val context = LocalContext.current
    val graph = remember { context.metroGraph<ViewMenuGraph>() }
    val looks by remember { context.metroGraph<LibraryMosaicsGraph>().libraryMosaics.looks }
        .collectAsStateWithLifecycle()
    val series = remember(looks, view.id) { looks.series(view.id).sortedBy { it.manga.title.lowercase() } }
    AlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismissRequest) { Text(stringResource(MR.strings.action_cancel)) }
        },
        title = { Text(stringResource(MR.strings.neiro_view_cover_series)) },
        text = {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(88.dp),
                modifier = Modifier.heightIn(max = 480.dp),
            ) {
                items(series, key = { it.id }) { item ->
                    Column(
                        Modifier
                            .padding(4.dp)
                            .fillMaxWidth(),
                    ) {
                        MangaCover.Book(
                            data = item.manga.asMangaCover(),
                            modifier = Modifier.fillMaxWidth(),
                            contentDescription = item.manga.title,
                            onClick = {
                                onDismissRequest()
                                graph.appScope.launch { graph.viewImages.setSeries(view.id, item.manga) }
                            },
                        )
                        Text(
                            text = item.manga.title,
                            modifier = Modifier.padding(top = 2.dp),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        },
    )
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
    val viewImages: ViewImages
    val getCategories: GetCategories
    val renameCategory: RenameCategory
    val deleteCategory: DeleteCategory
    val libraryPreferences: LibraryPreferences
    val viewLocks: ViewLocks
}
