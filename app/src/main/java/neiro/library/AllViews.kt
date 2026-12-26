package neiro.library

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.KeyboardArrowDown
import neiro.look.appLook
import neiro.look.grouped
import neiro.look.lookColors
import neiro.look.lookSelected
import neiro.story.Quiet
import neiro.ui.SheetInset
import neiro.ui.TitledSheet
import tachiyomi.domain.category.model.Category
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/** What [AllViews] takes at the end of the views' words. */
internal val ALL_VIEWS = 48.dp

/** Opens all views at once, for when there are too many to find as words. */
@Composable
internal fun AllViews() {
    var isOpen by remember { mutableStateOf(false) }
    IconButton(onClick = { isOpen = true }, modifier = Modifier.size(ALL_VIEWS)) {
        Icon(MaterialSymbols.Rounded.KeyboardArrowDown, contentDescription = stringResource(MR.strings.categories))
    }
    if (isOpen) AllViewsSheet { isOpen = false }
}

/** The views to go to, over the library or on the way there. With All alone there is nowhere to go. */
@Composable
internal fun AllViewsSheet(onDismiss: () -> Unit) {
    val tree = rememberSideTree()
    val selected by LibraryViews.instance.selected.collectAsStateWithLifecycle()
    // Subviews under their own
    val views = remember(tree) { tree.nodes.flatMap { node -> listOf(node.view) + node.children } }
    if (views.size < 2) {
        if (views.isNotEmpty()) LaunchedEffect(Unit) { onDismiss() }
        return
    }
    val top = remember(tree) { tree.nodes.mapTo(HashSet()) { it.view.id } }
    val shown = views.find { it.id == selected } ?: tree.shown
    val at = views.indexOfFirst { it.id == shown?.id }
    val listed = LibraryListed.current
    val looks = rememberViewLooks()
    val unread = rememberUnread(looks)
    val switcher = ViewSwitcher(looks, rememberViewMenu(), rememberViewUnlocker())
    TitledSheet(stringResource(MR.strings.categories), onDismiss, fullHeight = true) {
        LazyColumn(
            state = rememberLazyListState((at - 3).coerceAtLeast(0)),
            modifier = Modifier.padding(top = 8.dp),
            contentPadding = WindowInsets.navigationBars.asPaddingValues(),
        ) {
            items(views, key = { it.id }) { view ->
                ViewRow(
                    view = view,
                    isMinor = view.id !in top,
                    isShown = view.id == shown?.id,
                    count = listed?.count?.invoke(view),
                    // Those of the whole view, not of what a search or filter leaves
                    unread = if (listed?.narrowed == true) 0 else unread(view),
                    switcher = switcher,
                    onPicked = onDismiss,
                )
            }
        }
    }
}

@Composable
private fun ViewRow(
    view: Category,
    isMinor: Boolean,
    isShown: Boolean,
    count: Int?,
    unread: Long,
    switcher: ViewSwitcher,
    onPicked: () -> Unit,
) {
    val name = viewName(view)
    val look = switcher.look(view)
    val scheme = MaterialTheme.colorScheme
    val lookMark = if (isShown) lookSelected() else null
    // On Material's own mark
    val onMark = scheme.onSecondaryContainer.takeIf { isShown && lookMark == null }
    val mark = lookMark ?: if (isShown) Modifier.background(scheme.secondaryContainer) else Modifier
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(mark)
            .semantics { selected = isShown }
            .combinedClickable(
                role = Role.Tab,
                onLongClick = { switcher.unlocker.hold(view, name) { switcher.menu.open(view, ViewMenuPlace.Sheet) } },
                onClick = {
                    switcher.unlocker.open(view, name) {
                        LibraryViews.instance.select(view.id)
                        onPicked()
                    }
                },
            )
            .heightIn(min = 52.dp)
            .padding(start = SheetInset + if (isMinor) 24.dp else 0.dp, end = SheetInset, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = name,
                style = appLook.fitted(MaterialTheme.typography.titleMedium, name),
                color = onMark ?: if (isMinor) lookColors.mid else lookColors.ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (unread > 0) {
                Quiet(
                    text = "${grouped(unread.toInt())} ${stringResource(MR.strings.unread).lowercase()}",
                    color = onMark ?: lookColors.mid,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        ViewMarks(look, Modifier.padding(start = 6.dp), onMark)
        ViewMenu(switcher.menu, view, ViewMenuPlace.Sheet)
        if (count != null && !look.locked) {
            Quiet(
                text = grouped(count),
                modifier = Modifier.padding(start = 12.dp),
                color = onMark ?: lookColors.mid,
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}
