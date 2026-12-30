package neiro.look

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.more.settings.LocalPreferenceHighlighted
import eu.kanade.presentation.more.settings.LocalPreferenceMinHeight
import eu.kanade.presentation.more.settings.widget.highlightBackground
import eu.kanade.presentation.util.formatChapterNumber
import eu.kanade.tachiyomi.util.lang.toTimestampString
import kotlinx.datetime.TimeZoneContext
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Delete
import mihon.icons.materialsymbols.rounded.Favorite
import neiro.history.rememberPick
import neiro.more.rowPadding
import neiro.settings.endOf
import neiro.settings.newSettingDot
import tachiyomi.domain.history.model.HistoryWithRelations
import tachiyomi.domain.manga.model.MangaCover
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.DISABLED_ALPHA
import tachiyomi.presentation.core.i18n.stringResource
import java.time.format.DateTimeFormatter

/** A series in a list: its cover and name, [line] under it, [end] at the end. [open]: its [UnderCoverRow]s follow. */
@Composable
internal fun CoverRow(
    cover: MangaCover,
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onClickCover: (() -> Unit)? = null,
    read: Boolean = false,
    selected: Boolean = false,
    open: Boolean = false,
    end: @Composable RowScope.() -> Unit,
    line: @Composable RowScope.() -> Unit,
) {
    val look = appLook
    TouchRow(selected, Rail(above = false, below = true).takeIf { open }, onClick, onLongClick, modifier) {
        val faded = Modifier.alpha(if (read) DISABLED_ALPHA else 1f)
        val touch = if (onClickCover == null) {
            Modifier
        } else {
            Modifier
                .combinedClickable(role = Role.Button, onLongClick = onLongClick, onClick = onClickCover)
                .semantics { contentDescription = title }
        }
        // The rail doesn't show through a faded cover
        Box(Modifier.padding(vertical = 4.dp).background(lookColors.bg).then(touch)) {
            look.cover(cover, title, Modifier.width(COVER).then(faded))
        }
        Column(Modifier.weight(1f).padding(start = BESIDE, top = 8.dp, end = 8.dp, bottom = 8.dp).then(faded)) {
            Text(
                text = title,
                style = look.fitted(MaterialTheme.typography.titleMedium, title),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically, content = line)
        }
        end()
    }
}

/** A chapter of the open [CoverRow] over it, in line with its name. */
@Composable
internal fun UnderCoverRow(
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    read: Boolean,
    selected: Boolean,
    last: Boolean,
    modifier: Modifier = Modifier,
    end: @Composable RowScope.() -> Unit,
    line: @Composable RowScope.() -> Unit,
) = TouchRow(selected, Rail(above = true, below = !last, done = read), onClick, onLongClick, modifier) {
    Row(
        modifier = Modifier
            .weight(1f)
            .padding(start = COVER + BESIDE)
            .alpha(if (read) DISABLED_ALPHA else 1f),
        verticalAlignment = Alignment.CenterVertically,
        content = line,
    )
    end()
}

@Composable
private fun TouchRow(
    selected: Boolean,
    rail: Rail?,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    modifier: Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    val look = appLook
    Row(
        modifier = modifier
            .pickedRow(selected)
            .then(if (rail != null) look.rail(rail, look.margin + COVER / 2) else Modifier)
            .semantics { if (selected) this.selected = true }
            .combinedClickable(onLongClick = onLongClick, onClick = onClick)
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(start = look.margin, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/** What was read, by its cover, in every look the size it has in Updates. Always true: Mihon's row isn't used. */
@Composable
fun historyRow(
    history: HistoryWithRelations,
    timeFormatter: DateTimeFormatter,
    onClickCover: () -> Unit,
    onClickResume: () -> Unit,
    onClickDelete: () -> Unit,
    onClickFavorite: () -> Unit,
    modifier: Modifier,
): Boolean {
    val colors = lookColors
    val pick = rememberPick(history.mangaId)
    val toggle = pick?.toggle
    CoverRow(
        cover = history.coverData,
        title = history.title,
        onClick = toggle ?: onClickResume,
        modifier = modifier,
        selected = pick?.isPicked == true,
        onLongClick = pick?.hold,
        onClickCover = onClickCover.takeIf { toggle == null },
        end = {
            if (toggle != null) return@CoverRow
            if (!history.coverData.isMangaFavorite) {
                IconButton(onClick = onClickFavorite) {
                    Icon(
                        lookIcon(LookIcon.FAVOURITE, MaterialSymbols.Rounded.Favorite),
                        contentDescription = stringResource(MR.strings.add_to_library),
                        tint = colors.ink,
                    )
                }
            }
            IconButton(onClick = onClickDelete) {
                Icon(
                    MaterialSymbols.Rounded.Delete,
                    contentDescription = stringResource(MR.strings.action_delete),
                    tint = colors.mid,
                )
            }
        },
    ) {
        val readAt = remember(timeFormatter, history.readAt) {
            history.readAt?.toTimestampString(timeFormatter, TimeZoneContext.System.currentTimeZone())?.takeIf {
                it.isNotEmpty()
            }
        }
        val chapter = if (history.chapterNumber > -1) {
            stringResource(MR.strings.display_mode_chapter, formatChapterNumber(history.chapterNumber))
        } else {
            null
        }
        Text(
            text = listOfNotNull(chapter, readAt).dotted(),
            style = MaterialTheme.typography.bodySmall,
            color = colors.mid,
        )
    }
    return true
}

/** A setting: its name, what it's set to, and its control at the end. */
@Composable
fun lookSettingsRow(
    modifier: Modifier,
    title: String?,
    subcomponent: @Composable (ColumnScope.() -> Unit)?,
    icon: @Composable (() -> Unit)?,
    onClick: (() -> Unit)?,
    widget: @Composable (() -> Unit)?,
    enabled: Boolean,
): Boolean {
    if (LocalLook.current == Look.MATERIAL) return false
    val look = appLook
    val faded = Modifier.alpha(if (enabled) 1f else DISABLED_ALPHA)
    Row(
        modifier = modifier
            .highlightBackground(LocalPreferenceHighlighted.current)
            .heightIn(min = LocalPreferenceMinHeight.current)
            .clickable(enabled = enabled && onClick != null) { onClick?.invoke() }
            .fillMaxWidth()
            // The parts under the title come with 16 at the sides of their own
            .padding(horizontal = look.margin - INNER),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon?.let { Box(Modifier.padding(start = INNER).widthIn(min = 32.dp).then(faded)) { it() } }
        Column(Modifier.weight(1f).padding(vertical = rowPadding(14.dp)).then(faded)) {
            title?.takeIf { it.isNotBlank() }?.let {
                var end by remember { mutableStateOf<Offset?>(null) }
                Text(
                    text = it,
                    onTextLayout = { layout -> end = endOf(layout) },
                    modifier = newSettingDot(it) { end }.padding(horizontal = INNER),
                    style = look.fitted(MaterialTheme.typography.titleMedium, it),
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            subcomponent?.invoke(this)
        }
        widget?.let { Box(Modifier.padding(end = INNER)) { it() } }
    }
    return true
}

@Composable
fun lookSettingsHeading(title: String, highlighted: Boolean): Boolean {
    if (LocalLook.current == Look.MATERIAL) return false
    val look = appLook
    Text(
        text = title,
        modifier = Modifier
            .fillMaxWidth()
            .highlightBackground(highlighted)
            .padding(start = look.margin, end = look.margin, top = 24.dp, bottom = 6.dp)
            .semantics { heading() },
        style = look.fitted(lookListHeading() ?: MaterialTheme.typography.titleMedium, title),
    )
    return true
}

private val COVER = 44.dp
private val BESIDE = 12.dp
private val INNER = 16.dp
