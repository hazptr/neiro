package neiro.story

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.util.formatChapterNumber
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Close
import neiro.look.appLook
import neiro.look.line.LineThin
import neiro.look.lookColors
import neiro.place.ReadOnList
import neiro.setup.Answer
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/** "Read to 32 on Kitsu" over the page's foot, once the page is still: marks it read here too, or goes. */
@Composable
internal fun OnListLine(story: Story, bar: SnackbarHostState, isHidden: Boolean, modifier: Modifier = Modifier) {
    val model = story.model
    val read = model.onList
    // On its way out it stays as it was
    var shown by remember { mutableStateOf(read) }
    if (read != null) shown = read
    AnimatedVisibility(
        visible = read != null && !isHidden && story.tracking.isIn,
        modifier = modifier,
        enter = expandVertically(expandFrom = Alignment.Top),
        exit = shrinkVertically(shrinkTowards = Alignment.Top),
    ) {
        shown?.let { OnListLine(it, onMark = { model.markOnList(bar) }, onClose = model::waveOffList) }
    }
}

@Composable
private fun OnListLine(read: ReadOnList, onMark: () -> Unit, onClose: () -> Unit) {
    val colors = lookColors
    val to = formatChapterNumber(read.to)
    val range = if (read.from == read.to) to else "${formatChapterNumber(read.from)}–$to"
    FlowRow(
        modifier = Modifier
            .background(colors.bg)
            .drawBehind { drawRect(colors.rule, size = size.copy(height = LineThin.toPx())) }
            .pointerInput(Unit) {}
            .windowInsetsPadding(pageInsets().only(WindowInsetsSides.Horizontal))
            .fillMaxWidth()
            .padding(
                start = appLook.margin,
                top = 6.dp,
                end = (appLook.margin - 12.dp).coerceAtLeast(0.dp),
                bottom = 6.dp,
            ),
        horizontalArrangement = Arrangement.End,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(MR.strings.neiro_story_read_to, to, read.tracker),
            modifier = Modifier.weight(1f).widthIn(min = 148.dp),
            color = colors.ink,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .clickable(role = Role.Button, onClick = onMark)
                    .defaultMinSize(48.dp, 48.dp)
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Answer(stringResource(MR.strings.neiro_story_mark_read, range), colors.accent)
            }
            IconButton(onClick = onClose) {
                Icon(MaterialSymbols.Rounded.Close, stringResource(MR.strings.action_close), tint = colors.mid)
            }
        }
    }
}
