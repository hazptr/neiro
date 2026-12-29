package neiro.downloads

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.components.DropdownMenu
import eu.kanade.presentation.components.DropdownMenuItem
import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.ui.home.DownloadsRoute
import mihon.core.metro.metroGraph
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Close
import mihon.icons.materialsymbols.rounded.KeyboardArrowDown
import mihon.icons.materialsymbols.rounded.KeyboardArrowUp
import mihon.icons.materialsymbols.rounded.MoreVert
import mihon.icons.materialsymbols.rounded.Public
import mihon.icons.materialsymbols.rounded.Refresh
import neiro.home.isCurrentTab
import neiro.look.FoldPart
import neiro.look.ListUnfolds
import neiro.look.UnfoldingRows
import neiro.look.appLook
import neiro.look.buildInPieces
import neiro.look.dotted
import neiro.look.lookColors
import neiro.look.lookListHeading
import neiro.setup.Answer
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/** What failed, on top of the queue: folded away while other chapters are still to be downloaded. */
@Stable
class FailedChapters internal constructor(
    private val list: LazyListState,
    /** As the user set it until they leave the screen. */
    private val choice: MutableState<Boolean?>,
    private val onRetry: (List<Download>) -> Unit,
    private val onRemove: (List<Download>) -> Unit,
) {
    internal var page by mutableStateOf(QueuePage())

    private val isOpen get() = choice.value ?: page.sections.isEmpty()

    private val unfolds = ListUnfolds { list.layoutInfo }

    /** Whether its rows are listed, which they are until they are shut, and how many while it moves. */
    private var isMoving by mutableStateOf(false)
    private var cut by mutableStateOf<Int?>(null)

    /** How many of them are more than the room they take, on their way in. */
    private var built by mutableIntStateOf(Int.MAX_VALUE)

    /** Goes on the list. */
    @Composable
    fun modifier(): Modifier {
        val rows = cut
        LaunchedEffect(rows) { if (rows != null && built < rows) buildInPieces(rows) { built = it } }
        return unfolds.modifier()
    }

    internal fun open() {
        unfolds.settle()
        choice.value = true
        list.requestScrollToItem(0)
    }

    private fun toggle() {
        val isOpening = !isOpen
        val all = page.failed.sumOf { it.downloads.size + 1 }
        val part = unfolds.parts.firstOrNull() ?: FoldPart.of(
            all = all,
            first = "$KEY-why-0",
            after = END,
            at = 1,
            // Without the head and what is after them, which is lower than a row
            rest = list.layoutInfo.totalItemsCount - all - 2,
            unfolds = unfolds,
            isOpening = isOpening,
        )?.also {
            cut = it.rows
            if (isOpening) built = 0
        }
        choice.value = isOpening
        if (part == null) return
        isMoving = true
        unfolds.move(part, isOpening) {
            isMoving = false
            cut = null
            built = Int.MAX_VALUE
        }
    }

    /** Over the queue in its [scope]. */
    fun over(scope: LazyListScope) = with(scope) {
        if (page.failed.isEmpty()) return@with
        item(key = KEY, contentType = KEY) {
            Head(page.failedCount, isOpen, ::toggle, onRemove = { onRemove(all()) }, onRetry = { onRetry(all()) })
        }
        if (isOpen || isMoving) UnfoldingRows(this, unfolds).rows(cut ?: Int.MAX_VALUE)
        item(key = END, contentType = END) { Spacer(Modifier.height(8.dp)) }
    }

    /** Goes on what follows in place of its own motion while they unfold, as that would run after them; else null. */
    val moving: Modifier? get() = if (unfolds.isMoving) unfolds.tail else null

    /** After everything in the [scope]. */
    fun after(scope: LazyListScope) = unfolds.end(scope)

    private fun all() = page.failed.flatMap { it.downloads }

    /** The first [count] rows. */
    private fun LazyListScope.rows(count: Int) {
        var left = count
        page.failed.forEachIndexed { at, group ->
            if (left-- <= 0) return
            item(key = "$KEY-why-$at", contentType = "$KEY-why") { Reason(group) }
            val downloads = if (left < group.downloads.size) group.downloads.take(left) else group.downloads
            val before = count - left
            items(
                count = downloads.size,
                key = { "$KEY-${downloads[it].chapter.id}" },
                contentType = { "$KEY-row" },
            ) {
                val download = downloads[it]
                val isBuilt by remember(before + it) { derivedStateOf { before + it < built } }
                if (!isBuilt) return@items Spacer(Modifier.fillMaxWidth().height(rowHeight()))
                FailedRow(
                    download = download,
                    reason = group.reason,
                    onRetry = { onRetry(listOf(download)) },
                    onRemove = { onRemove(listOf(download)) },
                )
            }
            left -= downloads.size
        }
    }

    private companion object {
        // Unlike the keys of what can be dragged
        const val KEY = "failed"
        const val END = "failed-end"
    }
}

@Composable
fun rememberFailedChapters(
    page: QueuePage,
    list: LazyListState,
    onRetry: (List<Download>) -> Unit,
    onRemove: (List<Download>) -> Unit,
): FailedChapters {
    val context = LocalContext.current
    val choice = rememberSaveable { mutableStateOf<Boolean?>(null) }
    val failed = remember(list) { FailedChapters(list, choice, onRetry, onRemove).also { it.page = page } }
    failed.page = page

    val isHere = isCurrentTab(DownloadsRoute)
    LaunchedEffect(isHere) { if (!isHere) choice.value = null }

    val sights = remember { context.metroGraph<QueueSightsGraph>().queueSights }
    val asked = sights.failedAsked
    val hasFailed = page.failed.isNotEmpty()
    LaunchedEffect(asked, hasFailed) {
        if (!hasFailed) return@LaunchedEffect sights.dropFailedAsked()
        asked.collect {
            if (!it) return@collect
            asked.value = false
            failed.open()
        }
    }
    // The list would keep what was on top there
    DisposableEffect(hasFailed) {
        if (hasFailed && !list.canScrollBackward) list.requestScrollToItem(0)
        onDispose {}
    }
    return failed
}

@Composable
private fun Head(count: Int, isOpen: Boolean, onToggle: () -> Unit, onRemove: () -> Unit, onRetry: () -> Unit) {
    val title = stringResource(MR.strings.neiro_updates_failed)
    val look = appLook
    val style = lookListHeading() ?: MaterialTheme.typography.titleSmall
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp, end = look.margin - WORD),
        horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .clickable(onClick = onToggle)
                .clearAndSetSemantics {
                    contentDescription = "$title, $count"
                    heading()
                    val toggle = { onToggle().let { true } }
                    if (isOpen) collapse(action = toggle) else expand(action = toggle)
                }
                .heightIn(min = 48.dp)
                .padding(start = look.margin, end = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(listOf(title, count.toString()).dotted(), color = lookColors.ink, style = style, maxLines = 1)
            Icon(
                imageVector = if (isOpen) {
                    MaterialSymbols.Rounded.KeyboardArrowUp
                } else {
                    MaterialSymbols.Rounded.KeyboardArrowDown
                },
                contentDescription = null,
                tint = lookColors.mid,
            )
        }
        // Under the title where there is no room beside it
        Row(Modifier.padding(start = look.margin - WORD)) {
            HeadWord(
                text = stringResource(MR.strings.action_remove),
                said = stringResource(MR.strings.neiro_queue_remove_all),
                color = lookColors.mid,
                onClick = onRemove,
            )
            HeadWord(
                text = stringResource(MR.strings.action_retry),
                said = stringResource(MR.strings.neiro_queue_retry_all),
                color = lookColors.accent,
                onClick = onRetry,
            )
        }
    }
}

@Composable
private fun HeadWord(text: String, said: String, color: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = WORD),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.clearAndSetSemantics { contentDescription = said }) { Answer(text, color) }
    }
}

/** In the source's own words, short until it is tapped. */
@Composable
private fun Reason(group: FailedGroup) {
    var isWhole by rememberSaveable(group.source, group.reason) { mutableStateOf(false) }
    var isCut by remember(group.reason) { mutableStateOf(false) }
    Text(
        text = group.reason ?: stringResource(MR.strings.unknown_error),
        modifier = Modifier
            .fillMaxWidth()
            .then(if (isCut || isWhole) Modifier.clickable { isWhole = !isWhole } else Modifier)
            .heightIn(min = 40.dp)
            .padding(start = appLook.margin, end = appLook.margin, top = 16.dp, bottom = 4.dp),
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall,
        maxLines = if (isWhole) Int.MAX_VALUE else 3,
        overflow = TextOverflow.Ellipsis,
        onTextLayout = { isCut = it.hasVisualOverflow },
    )
}

@Composable
private fun FailedRow(download: Download, reason: String?, onRetry: () -> Unit, onRemove: () -> Unit) {
    val context = LocalContext.current
    var isMenuOpen by remember { mutableStateOf(false) }
    val site = remember(download) { ChapterSite.of(download) }
    val name = download.chapter.name
    val source = download.source.name
    val said = listOf(download.manga.title, name, source, reason ?: stringResource(MR.strings.unknown_error))
        .joinToString()
    val actions = listOfNotNull(
        stringResource(MR.strings.action_retry) to onRetry,
        site?.let { stringResource(MR.strings.action_open_in_web_view) to { it.open(context) } },
        stringResource(MR.strings.action_remove) to onRemove,
    ).map { (label, action) -> CustomAccessibilityAction(label) { action().let { true } } }
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = ROW).padding(start = appLook.margin, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            Modifier.weight(1f).padding(vertical = 8.dp).clearAndSetSemantics {
                contentDescription = said
                customActions = actions
            },
        ) {
            Text(
                text = download.manga.title,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = listOf(name, source).dotted(),
                color = lookColors.mid,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box {
            IconButton(onClick = { isMenuOpen = true }) {
                Icon(MaterialSymbols.Rounded.MoreVert, stringResource(MR.strings.action_menu))
            }
            DropdownMenu(expanded = isMenuOpen, onDismissRequest = { isMenuOpen = false }) {
                FailedItems(site, onRetry, onRemove) { isMenuOpen = false }
            }
        }
    }
}

/** What can be done with a chapter that failed, in a menu, which each closes with [onChosen]. */
@Composable
internal fun FailedItems(site: ChapterSite?, onRetry: () -> Unit, onRemove: () -> Unit, onChosen: () -> Unit) {
    val context = LocalContext.current
    DropdownMenuItem(
        text = { Text(stringResource(MR.strings.action_retry)) },
        icon = MaterialSymbols.Rounded.Refresh,
        onClick = {
            onChosen()
            onRetry()
        },
    )
    if (site != null) {
        DropdownMenuItem(
            text = { Text(stringResource(MR.strings.action_open_in_web_view)) },
            icon = MaterialSymbols.Rounded.Public,
            onClick = {
                onChosen()
                site.open(context)
            },
        )
    }
    DropdownMenuItem(
        text = { Text(stringResource(MR.strings.action_remove)) },
        icon = MaterialSymbols.Rounded.Close,
        onClick = {
            onChosen()
            onRemove()
        },
    )
}

private val WORD = 12.dp
private val ROW = 56.dp

/** As high as a [FailedRow], also with large text. */
@Composable
private fun rowHeight(): Dp = with(LocalDensity.current) {
    val typography = MaterialTheme.typography
    (typography.bodyMedium.lineHeight.toDp() + typography.bodySmall.lineHeight.toDp() + 16.dp).coerceAtLeast(ROW)
}
