package neiro.chapters

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.components.AdaptiveSheet
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Search
import neiro.look.RadioButton
import neiro.look.lookColors
import neiro.uploads.ChapterUploads
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/**
 * [chapters] in their order, opened at the one [selected], with [title] above when set. For [reading], the read ones
 * are quiet.
 */
@Composable
internal fun ChapterPicker(
    chapters: List<Chapter>,
    selected: Long?,
    onDismiss: () -> Unit,
    onPick: (Chapter) -> Unit,
    title: String? = null,
    hasSearch: Boolean = true,
    reading: Boolean = false,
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
            if (hasSearch) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text(stringResource(MR.strings.action_search)) },
                    leadingIcon = { Icon(MaterialSymbols.Rounded.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            LazyColumn(
                modifier = Modifier.weight(1f, fill = false).selectableGroup(),
                state = rememberLazyListState((chapters.indexOfFirst { it.id == selected } - 3).coerceAtLeast(0)),
            ) {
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
                        subtitle = groupLabel(chapter).takeUnless {
                            reading && ChapterUploads.groupsOf(chapter).isEmpty()
                        },
                        color = if (reading && chapter.read) lookColors.done else Color.Unspecified,
                        onClick = { onPick(chapter) },
                        modifier = Modifier.padding(horizontal = 12.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun ChoiceRow(
    selected: Boolean,
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    color: Color = Color.Unspecified,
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
                color = color,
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
