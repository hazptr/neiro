package neiro.preview

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import eu.kanade.presentation.components.DropdownMenu
import eu.kanade.presentation.components.DropdownMenuItem
import eu.kanade.presentation.manga.components.MarkdownRender
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.util.system.copyToClipboard
import eu.kanade.tachiyomi.util.system.openInBrowser
import mihon.app.di.appGraph
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.ContentCopy
import mihon.icons.materialsymbols.rounded.Link
import mihon.icons.materialsymbols.rounded.OpenInNew
import mihon.icons.materialsymbols.rounded.Search
import neiro.look.SuggestionChip
import neiro.look.Word
import neiro.look.appLocale
import neiro.look.lookColors
import neiro.ui.SheetInset
import neiro.ui.TitledSheet
import tachiyomi.domain.manga.model.ExternalLink
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaTracker
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import java.text.NumberFormat

/** Mihon's tag menu (search, copy) around [content], which gets the function that opens it for a tag. */
@Composable
private fun TagMenuHost(
    onTagSearch: (String) -> Unit,
    onCopyTag: (String) -> Unit,
    content: @Composable (onTag: (String) -> Unit) -> Unit,
) {
    Box {
        var selected by remember { mutableStateOf<String?>(null) }
        DropdownMenu(expanded = selected != null, onDismissRequest = { selected = null }) {
            DropdownMenuItem(
                text = { Text(stringResource(MR.strings.action_search)) },
                icon = MaterialSymbols.Rounded.Search,
                onClick = {
                    selected?.let(onTagSearch)
                    selected = null
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(MR.strings.action_copy_to_clipboard)) },
                icon = MaterialSymbols.Rounded.ContentCopy,
                onClick = {
                    selected?.let(onCopyTag)
                    selected = null
                },
            )
        }
        content { selected = it }
    }
}

@Composable
private fun TagChip(text: String, onClick: () -> Unit) {
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
        SuggestionChip(
            onClick = onClick,
            label = {
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                )
            },
        )
    }
}

/**
 * Everything about the series: [head], summary, details with exact counts and the source's labelled facts, other titles, all
 * tags, links and trackers but those it is [linked] on, then [foot].
 */
@Composable
internal fun SeriesAboutSheet(
    manga: Manga,
    source: Source,
    linked: Set<MangaTracker>,
    onTagSearch: (String) -> Unit,
    onCopyTag: (String) -> Unit,
    onDismissRequest: () -> Unit,
    onEdit: (() -> Unit)?,
    head: @Composable () -> Unit,
    foot: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val locale = appLocale()
    TitledSheet(
        title = stringResource(MR.strings.preview_about),
        onDismissRequest = onDismissRequest,
        action = onEdit?.let {
            { Word(stringResource(MR.strings.action_edit), it, color = lookColors.accent) }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = SheetInset)
                .padding(top = 8.dp, bottom = 24.dp),
        ) {
            head()
            manga.description?.takeIf { it.isNotBlank() }?.let { description ->
                SectionTitle(stringResource(MR.strings.preview_summary))
                val loadImages = remember { context.appGraph.uiPreferences.imagesInDescription.get() }
                SelectionContainer { MarkdownRender(content = description, loadImages = loadImages) }
            }

            val details = buildList {
                manga.shownRating?.let {
                    val value = percent(it.score, locale)
                    val text = it.votes?.let { votes ->
                        pluralStringResource(
                            MR.plurals.preview_rating_from_votes,
                            votes,
                            value,
                            remember(votes, locale) { compactCount(votes.toLong(), locale) },
                        )
                    } ?: value
                    add(stringResource(MR.strings.preview_rating) to text)
                }
                val format = remember(locale) { NumberFormat.getIntegerInstance(locale) }
                statItems(manga.stats).forEach { add(stringResource(it.label) to format.format(it.count)) }
                manga.contentRating?.let {
                    add(stringResource(MR.strings.preview_content_rating) to stringResource(contentRatingLabel(it)))
                }
                val originalLanguage = manga.shownOriginalLanguage
                originalLanguage?.let {
                    add(stringResource(MR.strings.preview_original_language) to languageName(it, locale))
                }
                // The source's own language when the series doesn't say
                val language = manga.shownLanguage ?: runCatching { source.language }.getOrNull()
                language?.takeIf { it.isNotBlank() && it !in NO_LANGUAGE && it != originalLanguage }?.let {
                    add(stringResource(MR.strings.preview_language) to languageName(it, locale))
                }
                statusText(manga.status)?.let { add(stringResource(MR.strings.preview_status) to it) }
                manga.shownExtraInfo.forEach { add(it.label to it.value) }
            }
            if (details.isNotEmpty()) {
                SectionTitle(stringResource(MR.strings.preview_details))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    details.forEach { (label, value) ->
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            Text(
                                label,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(0.42f),
                            )
                            Text(value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(0.58f))
                        }
                    }
                }
            }

            val altTitles = remember(manga.altTitles, manga.title) { manga.shownAltTitles }
            if (altTitles.isNotEmpty()) {
                SectionTitle(stringResource(MR.strings.preview_other_titles))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    altTitles.forEach { title ->
                        // Long-press copies, as Mihon's own title does
                        Text(
                            text = title,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier
                                .fillMaxWidth()
                                .combinedClickable(
                                    onClick = {},
                                    onLongClick = { context.copyToClipboard(title, title) },
                                ),
                        )
                    }
                }
            }

            val tags = manga.genre.orEmpty()
            if (tags.isNotEmpty()) {
                SectionTitle(stringResource(MR.strings.preview_tags_count, tags.size))
                TagMenuHost(onTagSearch, onCopyTag) { onTag ->
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        tags.forEach { TagChip(it) { onTag(it) } }
                    }
                }
            }

            val trackers = remember(manga.trackers, linked) { manga.untracked(manga.shownTrackers, linked) }
            if (trackers.isNotEmpty()) {
                SectionTitle(stringResource(MR.strings.preview_trackers))
                LinkFlow { trackers.forEach { LinkChip(it, MaterialSymbols.Rounded.OpenInNew) } }
            }

            val links = remember(manga.externalLinks, manga.trackers, linked) {
                manga.untracked(manga.shownLinks, linked)
            }
            if (links.isNotEmpty()) {
                SectionTitle(stringResource(MR.strings.preview_links))
                LinkFlow { links.forEach { LinkChip(it, MaterialSymbols.Rounded.Link) } }
            }

            Spacer(Modifier.height(12.dp))
            foot()
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    val own = neiro.look.lookListHeading()
    if (own != null) {
        Text(text = text, style = own, modifier = Modifier.padding(top = 20.dp, bottom = 8.dp).semantics { heading() })
        return
    }
    Text(
        text = text.uppercase(appLocale()),
        style = MaterialTheme.typography.labelMedium,
        letterSpacing = 0.6.sp,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 20.dp, bottom = 8.dp).semantics { heading() },
    )
}

@Composable
private fun LinkFlow(content: @Composable () -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) { content() }
}

/**
 * A tonal chip for a link or tracker page, with the edition's language when the source gives one and the label
 * doesn't already say it; tap opens it. A tracker id Neiro has no page for is shown without the tap.
 */
@Composable
private fun LinkChip(link: ExternalLink, icon: ImageVector) {
    val context = LocalContext.current
    val locale = appLocale()
    val language = remember(link.label, link.language, locale) {
        link.language?.let { tag ->
            languageName(tag, locale).takeUnless { link.label.contains(it, ignoreCase = true) }
        }
    }
    val colors = MaterialTheme.colorScheme
    val opens = link.url.isNotEmpty()
    val shape = RoundedCornerShape(8.dp)
    Row(
        modifier = Modifier
            .heightIn(min = 32.dp)
            .clip(shape)
            .background(colors.surfaceContainerHigh)
            .then(
                if (opens) {
                    Modifier.combinedClickable(role = Role.Button, onClick = { context.openInBrowser(link.url) })
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (opens) Icon(icon, contentDescription = null, tint = colors.primary, modifier = Modifier.size(16.dp))
        Text(
            text = link.label,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        language?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSecondaryContainer,
                maxLines = 1,
                modifier = Modifier
                    .background(colors.secondaryContainer, MaterialTheme.shapes.extraSmall)
                    .padding(horizontal = 4.dp, vertical = 1.dp),
            )
        }
    }
}
