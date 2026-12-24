package neiro.look.cut

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import eu.kanade.presentation.browse.components.label
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.KeyboardArrowRight
import mihon.icons.materialsymbols.rounded.ArrowDropDown
import mihon.icons.materialsymbols.roundedfilled.Error
import neiro.filters.icon
import neiro.look.LookChip
import neiro.look.LookWords
import neiro.look.lookColors

/** One of the named buttons in a [PanelRow]; [isOn] shows in the accent. */
internal class PanelAction(
    val label: String,
    val icon: ImageVector,
    val isOn: Boolean = false,
    val onClick: () -> Unit,
    val onLongClick: (() -> Unit)? = null,
)

/** Buttons with their names as panels in one row, all as high as the highest. */
@Composable
internal fun PanelRow(actions: List<PanelAction>, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth().height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(Gutter),
    ) {
        actions.forEach { action ->
            ActionPanel(
                action = action,
                // As wide as its name asks for
                modifier = Modifier.weight(action.label.length.coerceIn(8, 12).toFloat()),
            )
        }
    }
}

@Composable
private fun ActionPanel(action: PanelAction, modifier: Modifier) {
    val colors = lookColors
    val content = if (action.isOn) colors.accent else colors.ink
    Column(
        modifier = modifier
            .fillMaxHeight()
            .clip(CoverCorners)
            .background(colors.tone)
            .combinedClickable(role = Role.Button, onLongClick = action.onLongClick, onClick = action.onClick)
            .heightIn(min = PANEL)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
    ) {
        Icon(action.icon, contentDescription = null, modifier = Modifier.size(20.dp), tint = content)
        Text(
            text = action.label,
            color = content,
            style = CutType.label.fitted(action.label),
            textAlign = TextAlign.Center,
            // A single word gets smaller before it breaks
            autoSize = TextAutoSize.StepBased(CutType.label.fontSize * 0.7f, CutType.label.fontSize, 0.5.sp),
            maxLines = if (' ' in action.label) 2 else 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private val PANEL = 56.dp

/** A filter or choice, in the accent while it is on. */
@Composable
internal fun CutChip(chip: LookChip) {
    val colors = lookColors
    val said = chip.contentDescription
    CutChoice(
        selected = chip.selected,
        onClick = chip.onClick,
        modifier = chip.modifier.then(if (said != null) Modifier.semantics { contentDescription = said } else Modifier),
        enabled = chip.enabled,
        role = chip.role,
        onClickLabel = chip.onClickLabel,
        onLongClick = chip.onLongClick,
        onLongClickLabel = chip.onLongClickLabel,
    ) {
        val icon = chip.icon ?: MaterialSymbols.RoundedFilled.Error.takeIf { chip.warning }
        icon?.let {
            Icon(
                imageVector = it,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = if (chip.warning && !chip.selected) colors.accent else LocalContentColor.current,
            )
        }
        if (chip.label.isNotEmpty()) {
            Text(
                text = chip.label,
                // Not by weight: a scrolling row has no width to share, and it would come out empty
                modifier = Modifier.widthIn(max = if (chip.maxWidth.isSpecified) chip.maxWidth else 260.dp),
                style = CutType.rowSmall.fitted(chip.label),
                textDecoration = if (chip.struckThrough) TextDecoration.LineThrough else null,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        chip.count?.let { Text(it.toString(), modifier = Modifier.alpha(0.72f), style = CutType.small, maxLines = 1) }
        chip.note?.let { Note(it) }
        if (chip.dropdown) {
            Icon(MaterialSymbols.Rounded.ArrowDropDown, contentDescription = null, modifier = Modifier.size(18.dp))
        }
    }
}

/** What isn't right, for a mark at the end of a word. */
@Composable
private fun Note(text: String) {
    Icon(
        MaterialSymbols.RoundedFilled.Error,
        contentDescription = text,
        modifier = Modifier.padding(start = 4.dp).size(16.dp),
    )
}

/** What a list can show, as tabs; what else can be done with it is in straight panels beside them. */
@Composable
internal fun CutWords(words: LookWords, modifier: Modifier) {
    val state = rememberLazyListState()
    val lead = if (words.lead != null) 1 else 0
    LaunchedEffect(words.selected) { words.selected?.let { state.animateScrollToItem(it + lead, -200) } }
    Row(verticalAlignment = Alignment.CenterVertically) {
        LazyRow(
            modifier = modifier.weight(1f).selectableGroup(),
            state = state,
            contentPadding = PaddingValues(
                start = if (words.inSheet) 24.dp else PageMargin,
                end = if (words.end == null) PageMargin else 8.dp,
            ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            words.lead?.let { item { Box(Modifier.padding(end = 8.dp)) { CutChip(it) } } }
            itemsIndexed(words.words) { index, word ->
                CutTab(
                    text = word.label,
                    selected = index == words.selected,
                    onClick = word.onClick,
                    modifier = word.modifier.widthIn(
                        max = if (word.maxWidth.isSpecified) word.maxWidth + 40.dp else 260.dp,
                    ),
                    count = word.count,
                    first = index == 0,
                    last = index == words.words.lastIndex,
                    onLongClick = word.onLongClick,
                    onLongClickLabel = word.onLongClickLabel,
                ) { word.note?.let { Note(it) } }
            }
            words.add?.let { item { Box(Modifier.padding(start = 8.dp)) { CutChip(it) } } }
        }
        words.end?.let { Box(Modifier.padding(end = PageMargin)) { CutChip(it) } }
    }
}

/** A row that leads on: its words, and an arrow. */
@Composable
internal fun CutLink(label: String, onClick: () -> Unit, modifier: Modifier) {
    val colors = lookColors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = PageMargin),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            color = colors.ink,
            style = CutType.row.fitted(label),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Icon(MaterialSymbols.AutoMirroredRounded.KeyboardArrowRight, contentDescription = null, tint = colors.mid)
    }
}
