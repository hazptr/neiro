package neiro.look

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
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
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Delete
import mihon.icons.materialsymbols.rounded.Favorite
import neiro.more.rowPadding
import neiro.settings.newSettingDot
import tachiyomi.domain.manga.model.MangaCover
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.DISABLED_ALPHA
import tachiyomi.presentation.core.i18n.stringResource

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
            Modifier.clickable(role = Role.Button, onClick = onClickCover).semantics { contentDescription = title }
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
            .then(if (selected) selectedRow() else Modifier)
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

@Composable
private fun selectedRow(): Modifier =
    lookSelected() ?: Modifier.background(MaterialTheme.colorScheme.secondary.copy(alpha = 0.22f))

/** What was read, by its cover. */
@Composable
internal fun HistoryRow(row: LookHistoryRow, modifier: Modifier) {
    val history = row.history
    val colors = lookColors
    CoverRow(
        cover = history.coverData,
        title = history.title,
        onClick = row.onClickResume,
        modifier = modifier,
        onClickCover = row.onClickCover,
        end = {
            if (!history.coverData.isMangaFavorite) {
                IconButton(onClick = row.onClickFavorite) {
                    Icon(
                        lookIcon(LookIcon.FAVOURITE, MaterialSymbols.Rounded.Favorite),
                        contentDescription = stringResource(MR.strings.add_to_library),
                        tint = colors.ink,
                    )
                }
            }
            IconButton(onClick = row.onClickDelete) {
                Icon(
                    MaterialSymbols.Rounded.Delete,
                    contentDescription = stringResource(MR.strings.action_delete),
                    tint = colors.mid,
                )
            }
        },
    ) {
        val readAt = remember(row.timeFormatter, history.readAt) {
            history.readAt?.toTimestampString(row.timeFormatter)?.takeIf { it.isNotEmpty() }
        }
        val chapter = if (history.chapterNumber > -1) {
            stringResource(MR.strings.display_mode_chapter, formatChapterNumber(history.chapterNumber))
        } else {
            null
        }
        Text(
            text = listOfNotNull(chapter, readAt).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = colors.mid,
        )
    }
}

/** A setting: its name, what it's set to, and its control at the end. */
@Composable
internal fun SettingsRow(row: LookSettingsRow, modifier: Modifier) {
    val look = appLook
    val faded = Modifier.alpha(if (row.enabled) 1f else DISABLED_ALPHA)
    Row(
        modifier = modifier
            .highlightBackground(LocalPreferenceHighlighted.current)
            .heightIn(min = LocalPreferenceMinHeight.current)
            .clickable(enabled = row.enabled && row.onClick != null) { row.onClick?.invoke() }
            .fillMaxWidth()
            // The parts under the title come with 16 at the sides of their own
            .padding(horizontal = look.margin - INNER),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        row.icon?.let { Box(Modifier.padding(start = INNER).width(32.dp).then(faded)) { it() } }
        Column(Modifier.weight(1f).padding(vertical = rowPadding(14.dp)).then(faded)) {
            row.title?.takeIf { it.isNotBlank() }?.let { title ->
                Text(
                    text = title,
                    modifier = newSettingDot(title).padding(horizontal = INNER),
                    style = look.fitted(MaterialTheme.typography.titleMedium, title),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            row.subcomponent?.invoke(this)
        }
        row.widget?.let { Box(Modifier.padding(end = INNER)) { it() } }
    }
}

@Composable
internal fun SettingsHeading(title: String, highlighted: Boolean) {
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
}

private val COVER = 44.dp
private val BESIDE = 12.dp
private val INNER = 16.dp
