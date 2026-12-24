package neiro.match

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import eu.kanade.presentation.components.AdaptiveSheet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Photo
import mihon.icons.materialsymbols.rounded.Search
import neiro.look.Checkbox
import neiro.look.RadioButton
import neiro.look.lookSheetShape
import neiro.uploads.ChapterUploads
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import kotlin.math.max
import kotlin.math.min

/**
 * What the sheet shows: the [state] for the choices [from], which are what Match sends; [allDiffers]: Match all would
 * send something else.
 */
private class Shown(val from: SheetChoices, val state: SheetState, val allDiffers: Boolean)

/**
 * The Match sheet of [data]'s rows: a card per old group, its strip, and the groups that fill its gaps; a card per
 * Which chapter? case. Picks fill the strips and the Match count as they are made; Match sends the moves on screen,
 * and waits while a newer pick is worked out. Match all sends every group fill ([SeriesSheet.acceptAll]); it shows
 * only when that differs from what Match sends.
 */
@Composable
internal fun MatchSheet(data: MatchSheetData, onMatch: (List<DownloadMove>) -> Unit, onDismiss: () -> Unit) {
    val sheet = data.sheet
    val scope = rememberCoroutineScope()
    var sending by remember { mutableStateOf(false) }
    var choices by rememberSaveable(stateSaver = ChoicesSaver) { mutableStateOf<SheetChoices?>(null) }
    LaunchedEffect(Unit) {
        if (choices == null) choices = withContext(Dispatchers.Default) { sheet.opening }
    }
    val current = choices
    val shown by produceState<Shown?>(null, current) {
        if (current == null) return@produceState
        value = withContext(Dispatchers.Default) {
            val state = sheet.state(current)
            Shown(from = current, state = state, allDiffers = sheet.allDiffers(state.moves))
        }
    }

    // Each change builds on the latest choices, so taps quicker than the sheet redraws all count
    fun update(change: (SheetChoices) -> SheetChoices) {
        choices = change(choices ?: return)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            dismissOnClickOutside = false,
        ),
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            val now = shown ?: return@Box
            val state = now.state
            SheetSurface {
                val rows = sheet.input.old.size
                SheetHeader(
                    title = data.title,
                    subtitle = pluralStringResource(MR.plurals.neiro_match_downloads, rows, rows),
                )
                SheetBody {
                    SeriesCards(
                        data = data,
                        state = state,
                        onToggle = { oldKey, candidate -> update { sheet.toggle(it, oldKey, candidate) } },
                        onPick = { oldId, target -> update { it.pick(oldId, target) } },
                    )
                }
                SheetButtons(
                    onCancel = onDismiss,
                    matches = state.moves.size,
                    // What is shown is what matches: not while a newer pick is worked out
                    enabled = !sending && state.moves.isNotEmpty() && now.from == choices,
                    onMatch = { onMatch(state.moves) },
                    showAll = now.allDiffers,
                    allEnabled = !sending,
                    onMatchAll = {
                        sending = true
                        scope.launch {
                            val moves = withContext(Dispatchers.Default) { sheet.allMoves }
                            if (moves.isEmpty()) sending = false else onMatch(moves)
                        }
                    },
                )
            }
        }
    }
}

/** Neiro's sheet look, in its own window. No drag handle: it isn't dragged away. */
@Composable
private fun SheetSurface(content: @Composable ColumnScope.() -> Unit) {
    val tall = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } >= 600.dp
    Surface(
        modifier = Modifier
            .widthIn(max = 640.dp)
            .fillMaxWidth()
            .statusBarsPadding()
            // Room above the sheet, except on a short (landscape) screen, where the cards need it
            .padding(top = if (tall) 48.dp else 0.dp),
        shape = lookSheetShape(or = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier.navigationBarsPadding().padding(top = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            content = content,
        )
    }
}

/** The sheet's title. */
@Composable
private fun SheetHeader(title: String, subtitle: String) {
    Column(modifier = Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 16.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ColumnScope.SheetBody(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .weight(1f, fill = false)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

/** Cancel, Match all (when [showAll]) and Match N. */
@Composable
private fun SheetButtons(
    onCancel: () -> Unit,
    matches: Int,
    enabled: Boolean,
    onMatch: () -> Unit,
    showAll: Boolean,
    allEnabled: Boolean,
    onMatchAll: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(MR.strings.action_cancel))
        }
        Spacer(modifier = Modifier.weight(1f))
        if (showAll) {
            OutlinedButton(onClick = onMatchAll, enabled = allEnabled, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(MR.strings.neiro_match_all))
            }
        }
        Button(
            onClick = onMatch,
            enabled = enabled,
            modifier = Modifier.heightIn(min = 48.dp),
            contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
        ) {
            Text(stringResource(MR.strings.neiro_match_button, matches), style = MaterialTheme.typography.titleMedium)
        }
    }
}

/** The cards of [state]. */
@Composable
private fun SeriesCards(
    data: MatchSheetData,
    state: SheetState,
    onToggle: (oldKey: String, candidate: String) -> Unit,
    onPick: (oldId: Long, target: Long?) -> Unit,
) {
    state.cards.forEach { card ->
        GroupCardView(
            card = card,
            oldSourceName = data.sheet.input.oldSourceName,
            onToggle = { candidate -> onToggle(card.key, candidate) },
        )
    }
    state.chapters.forEach { card ->
        ChapterCardView(
            card = card,
            preview = data.preview,
            onPick = { target -> onPick(card.question.old.id, target) },
        )
    }
}

@Composable
private fun QuestionCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp), content = content)
    }
}

/**
 * The group colours: 0 is the old group's own, a neutral grey no row uses; then the rows', from a set colour-blind
 * readers can tell apart (Okabe and Ito's), in light and dark variants. Past the set they repeat; the strip's gaps
 * still mark every change of group.
 */
@Composable
private fun groupColour(index: Int): Color {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    if (index == 0) return if (dark) OwnDark else OwnLight
    val palette = if (dark) DarkPalette else LightPalette
    return palette[(index - 1) % palette.size]
}

private val OwnLight = Color(0xFF4D4D4D)
private val OwnDark = Color(0xFFBDBDBD)

/** Orange, bluish green, reddish purple, blue, sky blue, vermillion; darkened where white would wash them out. */
private val LightPalette = listOf(
    Color(0xFFC77C00),
    Color(0xFF009E73),
    Color(0xFFB65E92),
    Color(0xFF0072B2),
    Color(0xFF3A9AD6),
    Color(0xFFD55E00),
)

/** Orange, bluish green, reddish purple, sky blue, yellow, vermillion; lightened for a dark surface. */
private val DarkPalette = listOf(
    Color(0xFFE69F00),
    Color(0xFF2EC49A),
    Color(0xFFE08FBF),
    Color(0xFF56B4E9),
    Color(0xFFF0E442),
    Color(0xFFF07A3A),
)

@Composable
private fun Dot(colour: Color) {
    Box(modifier = Modifier.size(12.dp).clip(CircleShape).background(colour))
}

@Composable
private fun GroupCardView(card: GroupCard, oldSourceName: String, onToggle: (String) -> Unit) {
    val noGroup = stringResource(MR.strings.neiro_match_no_group)
    val name = card.name ?: oldSourceName.ifBlank { noGroup }
    QuestionCard {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
            Dot(groupColour(0))
            Text(
                text = name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 12.dp),
            )
        }
        val description = if (card.onNew > 0) {
            stringResource(
                MR.strings.neiro_match_strip_on_new,
                name,
                card.placed,
                card.blocks.size,
                card.onNew,
            )
        } else {
            stringResource(MR.strings.neiro_match_strip, name, card.placed, card.blocks.size)
        }
        Strip(
            blocks = card.blocks,
            modifier = Modifier
                .padding(vertical = 4.dp)
                .clearAndSetSemantics { contentDescription = description },
        )
        Column {
            card.rows.forEach { row ->
                // Fills nothing: greyed as disabled; only tickable when that still changes something
                val idle = row.fills == 0
                val content = MaterialTheme.colorScheme.onSurface.let { if (idle) it.copy(alpha = DISABLED) else it }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(MaterialTheme.shapes.small)
                        .toggleable(value = row.ticked, enabled = row.enabled, role = Role.Checkbox) {
                            onToggle(row.candidate.key)
                        },
                ) {
                    Checkbox(checked = row.ticked, onCheckedChange = null, enabled = row.enabled)
                    Spacer(Modifier.width(12.dp))
                    Dot(groupColour(row.colour).let { if (idle) it.copy(alpha = DISABLED) else it })
                    Text(
                        text = row.candidate.name ?: noGroup,
                        style = MaterialTheme.typography.bodyLarge,
                        color = content,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(start = 12.dp),
                    )
                    Text(
                        text = row.fills.toString(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (idle) content else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 8.dp, end = 4.dp),
                    )
                }
            }
        }
    }
}

/** Material's alpha for disabled content. */
private const val DISABLED = 0.38f

/** Below this, blocks touch and draw as runs. */
private val MinBlock = 4.dp
private val BlockGap = 2.dp

/** Between two blocks of different groups or states: wider than [BlockGap], so a change shows without colour. */
private val ChangeGap = 5.dp
private val StripHeight = 22.dp

/**
 * Where a strip's blocks go across [width]: each one's left edge, their width, and whether they're apart ([BlockGap]
 * between any two) or drawn as runs. A change of group or state always has a [ChangeGap], narrowed when there are so
 * many changes that the blocks would vanish.
 */
private class StripLayout(blocks: List<StripBlock>, width: Float, density: Density) {
    val lefts: FloatArray
    val blockWidth: Float
    val separate: Boolean

    init {
        val count = blocks.size
        val changes = (1 until count).count { blocks[it].state != blocks[it - 1].state }
        val gap = with(density) { BlockGap.toPx() }
        val changeGap = min(with(density) { ChangeGap.toPx() }, width / 3 / max(changes, 1))
        val apart = (width - gap * (count - 1 - changes) - changeGap * changes) / count
        separate = apart >= with(density) { MinBlock.toPx() }
        blockWidth = if (separate) apart else (width - changeGap * changes) / count
        lefts = FloatArray(count)
        var x = 0f
        blocks.forEachIndexed { index, block ->
            if (index > 0) {
                x += blockWidth + when {
                    block.state != blocks[index - 1].state -> changeGap
                    separate -> gap
                    else -> 0f
                }
            }
            lefts[index] = x
        }
    }
}

/**
 * One block per download, oldest first: filled in its group's colour where it has a place, outlined where the new
 * series has the chapter already, striped where it has no place. Under it, the numbers where the strip starts, ends
 * and changes.
 */
@Composable
private fun Strip(blocks: List<StripBlock>, modifier: Modifier = Modifier) {
    val colours = (0..(blocks.maxOfOrNull { it.colour ?: 0 } ?: 0)).map { groupColour(it) }
    val empty = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)
    val stripe = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
    val outline = MaterialTheme.colorScheme.onSurfaceVariant
    val units = LocalDensity.current
    Column(modifier = modifier.fillMaxWidth()) {
        Canvas(modifier = Modifier.fillMaxWidth().height(StripHeight)) {
            val layout = StripLayout(blocks, size.width, units)
            val radius = if (layout.separate) minOf(layout.blockWidth / 2, 4.dp.toPx()) else 4.dp.toPx()
            val stroke = 1.5.dp.toPx()
            runs(blocks, layout.separate).forEach { (from, to, state) ->
                val left = layout.lefts[from]
                val right = layout.lefts[to] + layout.blockWidth
                val corner = CornerRadius(min(radius, (right - left) / 2))
                when (state) {
                    is BlockState.Placed ->
                        drawRoundRect(colours[state.colour], Offset(left, 0f), Size(right - left, size.height), corner)
                    BlockState.OnNew -> drawRoundRect(
                        color = outline,
                        topLeft = Offset(left + stroke / 2, stroke / 2),
                        size = Size(max(right - left - stroke, 0f), size.height - stroke),
                        cornerRadius = corner,
                        style = Stroke(stroke),
                    )
                    BlockState.Open -> {
                        drawRoundRect(empty, Offset(left, 0f), Size(right - left, size.height), corner)
                        stripes(stripe, left, right)
                    }
                }
            }
        }
        StripLabels(blocks)
    }
}

/** Runs of blocks in one state, as (first index, last index, state); one block per run when [separate]. */
private fun runs(blocks: List<StripBlock>, separate: Boolean): List<Triple<Int, Int, BlockState>> {
    val runs = mutableListOf<Triple<Int, Int, BlockState>>()
    blocks.forEachIndexed { index, block ->
        val last = runs.lastOrNull()
        if (!separate && last != null && last.third == block.state) {
            runs[runs.lastIndex] = last.copy(second = index)
        } else {
            runs += Triple(index, index, block.state)
        }
    }
    return runs
}

private fun DrawScope.stripes(colour: Color, left: Float, right: Float) {
    val spacing = 6.dp.toPx()
    val stroke = 2.dp.toPx()
    clipRect(left = left, right = right) {
        var x = left - size.height
        while (x < right) {
            drawLine(colour, Offset(x, size.height), Offset(x + size.height, 0f), strokeWidth = stroke)
            x += spacing
        }
    }
}

/** The chapter numbers at the strip's start, end and where it changes, as many as fit; none for unnumbered ones. */
@Composable
private fun StripLabels(blocks: List<StripBlock>) {
    val marks = remember(blocks) {
        val ends = runs(blocks, separate = false).map { it.second }
        (listOf(0, blocks.lastIndex) + ends).distinct().sorted().filter { label(blocks[it].chapter) != null }
    }
    val style = MaterialTheme.typography.labelSmall
    val colour = MaterialTheme.colorScheme.onSurfaceVariant
    val units = LocalDensity.current
    Layout(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        content = {
            marks.forEach { index ->
                Text(text = label(blocks[index].chapter).orEmpty(), style = style, color = colour, maxLines = 1)
            }
        },
    ) { measurables, constraints ->
        val placeables = measurables.map { it.measure(constraints.copy(minWidth = 0)) }
        val width = constraints.maxWidth
        val strip = StripLayout(blocks, width.toFloat(), units)
        val height = placeables.maxOfOrNull { it.height } ?: 0
        val gap = 8.dp.roundToPx()
        layout(width, height) {
            // Start and end first, then the changes that don't crowd them
            val order = marks.indices.sortedBy { if (marks[it] == 0 || marks[it] == blocks.lastIndex) 0 else 1 }
            val taken = mutableListOf<IntRange>()
            order.forEach { i ->
                val placeable = placeables[i]
                val center = (strip.lefts[marks[i]] + strip.blockWidth / 2).toInt()
                val x = (center - placeable.width / 2).coerceIn(0, max(0, width - placeable.width))
                val range = (x - gap)..(x + placeable.width + gap)
                if (taken.any { it.first <= range.last && range.first <= it.last }) return@forEach
                taken += range
                placeable.place(x, 0)
            }
        }
    }
}

/** [chapter]'s number as shown, null when it has none. */
private fun label(chapter: Chapter): String? {
    if (!chapter.isRecognizedNumber) return null
    val number = chapter.chapterNumber
    return if (number % 1.0 == 0.0) number.toLong().toString() else number.toString()
}

/** A Which chapter? card: the row's download, then the chapters it could go to. */
@Composable
private fun ChapterCardView(card: ChapterCard, preview: suspend (Chapter) -> FirstPage?, onPick: (Long?) -> Unit) {
    val question = card.question
    var more by rememberSaveable(question.old.id) { mutableStateOf(false) }
    val thumb by produceState<FirstPage?>(null, question.old.id) { value = preview(question.old) ?: FirstPage(null) }

    QuestionCard {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
            Thumb(thumb, Modifier.size(width = 48.dp, height = 64.dp))
            Column(modifier = Modifier.padding(start = 16.dp)) {
                Text(
                    text = groupLabel(question.old),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = question.old.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Text(
            text = stringResource(MR.strings.neiro_match_goes_to),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 12.dp),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(top = 8.dp, bottom = 12.dp)
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            card.shown.forEach { chapter ->
                CandidateCard(chapter, selected = card.selected == chapter.id, onClick = { onPick(chapter.id) })
            }
        }
        Column(modifier = Modifier.selectableGroup()) {
            if (card.all.size > card.shown.size) {
                TextButton(onClick = { more = true }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(MR.strings.neiro_match_more))
                }
            }
            ChoiceRow(
                selected = card.selected == null,
                title = stringResource(MR.strings.neiro_match_leave),
                onClick = { onPick(null) },
            )
        }
    }
    if (more) {
        ChapterPicker(
            chapters = card.all,
            selected = card.selected,
            onDismiss = { more = false },
            onPick = {
                onPick(it.id)
                more = false
            },
        )
    }
}

/** The row's first page, its top; a page icon when it can't be read. */
@Composable
private fun Thumb(page: FirstPage?, modifier: Modifier) {
    val shaped = modifier.clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
    val bitmap = page?.thumb
    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            alignment = Alignment.TopCenter,
            modifier = shaped,
        )
    } else {
        Box(shaped, contentAlignment = Alignment.Center) {
            // Read and failed: a page icon; still reading: empty
            if (page != null) {
                Icon(
                    imageVector = MaterialSymbols.Rounded.Photo,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** A chapter to pick: its number big (when it has one), its name and group. */
@Composable
private fun CandidateCard(chapter: Chapter, selected: Boolean, onClick: () -> Unit) {
    val colours = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier = Modifier
            .width(132.dp)
            .clip(shape)
            .background(
                if (selected) {
                    colours.primary.copy(alpha = 0.12f).compositeOver(colours.surfaceContainerLowest)
                } else {
                    colours.surfaceContainer
                },
            )
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) colours.primary else colours.outlineVariant,
                shape = shape,
            )
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(8.dp),
    ) {
        if (chapter.isRecognizedNumber) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(88.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (selected) colours.surfaceContainerLowest else colours.surfaceContainerHighest),
            ) {
                Text(
                    text = label(chapter).orEmpty(),
                    style = MaterialTheme.typography.headlineMedium,
                    color = if (selected) colours.primary else colours.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.Center),
                )
                RadioButton(selected = selected, onClick = null, modifier = Modifier.align(Alignment.TopEnd))
            }
        } else {
            // No number to show: no empty tile, just the radio
            RadioButton(selected = selected, onClick = null, modifier = Modifier.align(Alignment.End))
        }
        Text(
            text = chapter.name,
            style = MaterialTheme.typography.bodyMedium,
            color = colours.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 8.dp),
        )
        Text(
            text = groupLabel(chapter),
            style = MaterialTheme.typography.labelMedium,
            color = colours.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** More, and Match to chapter…: every chapter on offer, in order, with search; [title] above when set. */
@Composable
internal fun ChapterPicker(
    chapters: List<Chapter>,
    selected: Long?,
    onDismiss: () -> Unit,
    onPick: (Chapter) -> Unit,
    title: String? = null,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val shown = remember(chapters, query) {
        val wanted = query.trim()
        chapters.filter { chapter ->
            wanted.isEmpty() ||
                chapter.name.contains(wanted, ignoreCase = true) ||
                ChapterUploads.groupsOf(chapter).any { it.contains(wanted, ignoreCase = true) }
        }
    }
    AdaptiveSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.padding(vertical = 16.dp)) {
            if (title != null) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                )
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(stringResource(MR.strings.action_search)) },
                leadingIcon = { Icon(MaterialSymbols.Rounded.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )
            LazyColumn(modifier = Modifier.weight(1f, fill = false).selectableGroup()) {
                if (shown.isEmpty()) {
                    item(key = "empty") {
                        Text(
                            text = stringResource(MR.strings.neiro_match_no_chapters),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(24.dp),
                        )
                    }
                }
                items(shown, key = { it.id }) { chapter ->
                    ChoiceRow(
                        selected = chapter.id == selected,
                        title = chapter.name,
                        subtitle = groupLabel(chapter),
                        onClick = { onPick(chapter) },
                        modifier = Modifier.padding(horizontal = 12.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ChoiceRow(
    selected: Boolean,
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 48.dp)
            .then(modifier),
    ) {
        RadioButton(selected = selected, onClick = null, modifier = Modifier.padding(end = 12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** [chapter]'s groups as the source credits them, or No group. */
@Composable
internal fun groupLabel(chapter: Chapter): String =
    ChapterUploads.groupsOf(chapter).joinToString(" & ").ifBlank {
        stringResource(MR.strings.neiro_match_no_group)
    }

/** Keeps the choices over a recreation: one string per ticked group, in order, or picked chapter. */
private val ChoicesSaver = Saver<SheetChoices?, ArrayList<String>>(
    save = { choices ->
        choices?.let {
            ArrayList(
                listOf("c") +
                    it.ticked.flatMap { (key, groups) -> groups.map { group -> "t$SEP$key$SEP$group" } } +
                    it.picks.map { (old, target) -> "p$SEP$old$SEP$target" },
            )
        }
    },
    restore = { saved ->
        saved.fold(SheetChoices()) { choices, line ->
            val parts = line.split(SEP)
            when (parts[0]) {
                "t" -> choices.toggle(parts[1], parts[2])
                "p" -> choices.pick(parts[1].toLong(), parts[2].toLong())
                else -> choices
            }
        }
    },
)

private const val SEP = "\u0000"
