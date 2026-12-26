package neiro.story

import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.icerock.moko.resources.StringResource
import eu.kanade.presentation.manga.components.MangaNotesDisplay
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.roundedfilled.Warning
import neiro.look.appLook
import neiro.look.dotted
import neiro.look.lookColors
import neiro.preview.SeriesAboutSheet
import neiro.preview.appLocale
import neiro.preview.nextDay
import neiro.preview.statusText
import tachiyomi.domain.manga.model.asMangaCover
import tachiyomi.domain.source.model.StubSource
import tachiyomi.domain.source.model.legacyLang
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/** Everything about the series that isn't about reading it: who made it, what it is about, and what tracks it. */
@Composable
internal fun StoryAbout(story: Story, onDismissRequest: () -> Unit) {
    val actions = story.actions

    // What leads away closes the sheet
    fun away(action: () -> Unit): () -> Unit = {
        onDismissRequest()
        action()
    }
    SeriesAboutSheet(
        manga = story.manga,
        source = story.state.source,
        onTagSearch = { tag -> away { actions.onTag(tag) }() },
        onCopyTag = actions.onCopy,
        onDismissRequest = onDismissRequest,
        head = { Names(story, ::away) },
    ) {
        val tracks = story.model.tracks.map { listOfNotNull(it.name, it.lastRead, it.score).dotted() }
        Fact(MR.strings.manga_tracking_tab, tracks.ifEmpty { listOf("–") }.joinToString("\n"), away(actions.onTracking))
        actions.onInterval?.let { onInterval ->
            val locale = appLocale()
            val next = story.nextUpdate?.let { nextDay(it.toEpochMilliseconds(), locale) }
            Fact(MR.strings.neiro_story_interval, next ?: "–", away(onInterval))
        }
        val notes = story.manga.notes.trim()
        if (notes.isEmpty()) {
            Fact(MR.strings.action_notes, "–", away(actions.onNotes))
        } else {
            Fact(MR.strings.action_notes, away(actions.onNotes)) { Box(it) { MangaNotesDisplay(notes, Modifier) } }
        }
        actions.onWebView?.let {
            Fact(MR.strings.action_open_in_web_view, "›", away(it), onLongClick = actions.onCopyLink)
        }
    }
}

/** The cover, and the names, which a tap searches for and holding copies. */
@Composable
private fun Names(story: Story, away: (() -> Unit) -> () -> Unit) {
    val actions = story.actions
    val manga = story.manga
    val source = story.state.source
    val coverLabel = stringResource(MR.strings.manga_cover)
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        appLook.cover(
            manga.asMangaCover(),
            manga.title,
            Modifier.width(96.dp).semantics { contentDescription = coverLabel }.clickable(
                role = Role.Button,
                onClick = away(actions.onCover),
            ),
        )
        Column(Modifier.weight(1f)) {
            Name(manga.title, away { actions.onSearch(manga.title, true) }, actions.onCopy, isTitle = true)
            listOf(manga.author, manga.artist).mapNotNull { it?.trim()?.ifEmpty { null } }.distinct().forEach { name ->
                Name(name, away { actions.onSearch(name, true) }, actions.onCopy)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (source is StubSource) {
                    Icon(
                        MaterialSymbols.RoundedFilled.Warning,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(end = 4.dp).size(16.dp),
                    )
                }
                val query = if (source.name.isBlank()) {
                    "srcid:${source.id}"
                } else {
                    """src:"${source.name}" lang:${source.legacyLang}"""
                }
                Name(story.state.sourceName, away { actions.onSearch(query, false) }, actions.onCopy)
            }
            statusText(manga.status)?.let { Quiet(it, Modifier.padding(vertical = 4.dp)) }
        }
    }
}

@Composable
private fun Name(text: String, onSearch: () -> Unit, onCopy: (String) -> Unit, isTitle: Boolean = false) {
    val type = MaterialTheme.typography
    Text(
        text = text.ifBlank { stringResource(MR.strings.unknown_title) },
        style = appLook.fitted(if (isTitle) type.titleMedium else type.bodyMedium, text),
        color = if (isTitle) lookColors.ink else lookColors.mid,
        modifier = Modifier
            .combinedClickable(
                onClickLabel = stringResource(MR.strings.action_search),
                onLongClickLabel = stringResource(MR.strings.action_copy_to_clipboard),
                onLongClick = { onCopy(text) },
                onClick = onSearch,
            )
            .then(if (isTitle) Modifier.semantics { heading() } else Modifier)
            .padding(vertical = 4.dp),
    )
}

/** What is set for the series, which a tap changes. */
@Composable
private fun Fact(
    label: StringResource,
    value: String,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) = Fact(label, onClick, onLongClick) { Text(value, it, style = MaterialTheme.typography.bodyMedium) }

@Composable
private fun Fact(
    label: StringResource,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    value: @Composable (Modifier) -> Unit,
) = Row(
    modifier = Modifier
        .fillMaxWidth()
        .combinedClickable(
            role = Role.Button,
            onLongClickLabel = stringResource(MR.strings.action_copy_to_clipboard).takeIf { onLongClick != null },
            onLongClick = onLongClick,
            onClick = onClick,
        )
        .heightIn(min = 48.dp)
        .padding(vertical = 6.dp),
    horizontalArrangement = Arrangement.spacedBy(16.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Quiet(stringResource(label), Modifier.weight(0.42f), maxLines = 2)
    value(Modifier.weight(0.58f))
}
