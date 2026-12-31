package neiro.look

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tachiyomi.domain.manga.model.MangaCover
import tachiyomi.presentation.core.components.material.DISABLED_ALPHA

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

private val COVER = 44.dp
private val BESIDE = 12.dp
