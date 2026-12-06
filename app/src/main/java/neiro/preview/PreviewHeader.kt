package neiro.preview

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.SuggestionChipDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.icerock.moko.resources.PluralsResource
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.util.system.copyToClipboard
import eu.kanade.tachiyomi.util.system.openInBrowser
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Favorite
import mihon.icons.materialsymbols.rounded.Group
import mihon.icons.materialsymbols.rounded.KeyboardArrowRight
import mihon.icons.materialsymbols.rounded.Translate
import mihon.icons.materialsymbols.roundedfilled.Star
import mihon.icons.materialsymbols.roundedfilled.Visibility
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.secondaryItemAlpha

/** Other titles on one line under the title, separated by dots; the chevron (or a tap) lists them all. */
@Composable
fun PreviewAltTitles(mangaId: Long, textAlign: TextAlign? = null) {
    val meta = rememberMangaMeta(mangaId) ?: return
    if (meta.altTitles.isEmpty()) return
    var showAll by rememberSaveable { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .secondaryItemAlpha()
            .combinedClickable(onClick = { showAll = true }),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = meta.altTitles.joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = textAlign,
            modifier = Modifier.weight(1f, fill = false),
        )
        Icon(
            imageVector = MaterialSymbols.Rounded.KeyboardArrowRight,
            contentDescription = stringResource(MR.strings.preview_other_titles),
            modifier = Modifier.size(20.dp),
        )
    }
    if (showAll) AltTitlesDialog(meta.altTitles) { showAll = false }
}

@Composable
private fun AltTitlesDialog(titles: List<String>, onDismissRequest: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(stringResource(MR.strings.preview_other_titles)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
            ) {
                titles.forEach { title ->
                    // Long-press copies, as Mihon's own title does
                    Text(
                        text = title,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier
                            .fillMaxWidth()
                            .combinedClickable(
                                onClick = {},
                                onLongClick = { context.copyToClipboard(title, title) },
                            ),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismissRequest) { Text(stringResource(MR.strings.action_close)) }
        },
    )
}

/**
 * The series' facts between the action buttons and the description, one chip each: the rating, the content rating,
 * the counts and the language, wrapping like the tag chips. Only for series whose source sets the preview members.
 */
@Composable
fun PreviewFactsRow(mangaId: Long, source: Source, centered: Boolean = false) {
    val meta = rememberMangaMeta(mangaId) ?: return
    val locale = appLocale()
    val language = remember(meta.originalLanguage, meta.language, source.id, locale) {
        // The original publication's language, as in the mockup; else the one the source serves
        (meta.originalLanguage ?: meta.language ?: runCatching { source.language }.getOrNull())
            ?.takeIf { it.isNotBlank() && it !in NO_LANGUAGE }
            ?.let { languageName(it, locale) }
    }
    val rating = meta.rating
    val content = meta.shownContentRating
    val stats = meta.stats?.let { stats ->
        listOfNotNull(
            stats.views?.let { Stat(MaterialSymbols.RoundedFilled.Visibility, it, MR.plurals.preview_stats_views) },
            stats.likes?.let { Stat(MaterialSymbols.Rounded.Favorite, it, MR.plurals.preview_stats_likes) },
            stats.followers?.let { Stat(MaterialSymbols.Rounded.Group, it, MR.plurals.preview_stats_followers) },
        )
    }.orEmpty()
    if (rating == null && content == null && language == null && stats.isEmpty()) return
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(
            8.dp,
            if (centered) Alignment.CenterHorizontally else Alignment.Start,
        ),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        rating?.let { RatingFact(it) }
        content?.let { ContentRatingFact(it) }
        stats.forEach { StatFact(it) }
        language?.let { LanguageFact(it) }
    }
}

/** One fact: outlined like the tag chips, or filled with [container] when given. */
@Composable
private fun FactChip(
    modifier: Modifier = Modifier,
    container: Color? = null,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    content: @Composable () -> Unit,
) {
    val shape = MaterialTheme.shapes.small
    Row(
        modifier = modifier
            .heightIn(min = 32.dp)
            .then(
                if (container != null) {
                    Modifier.background(container, shape)
                } else {
                    Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
                },
            )
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProvider(
            LocalContentColor provides contentColor,
            LocalTextStyle provides MaterialTheme.typography.labelLarge,
        ) {
            content()
        }
    }
}

@Composable
private fun FactIcon(icon: ImageVector, tint: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
}

/** ★, the score out of 10 and the vote count. */
@Composable
private fun RatingFact(rating: MangaMeta.Rating) {
    val locale = appLocale()
    val value = ratingValue(rating.score, locale)
    val count = rating.votes?.let { remember(it, locale) { compactCount(it.toLong(), locale) } }
    val votes = rating.votes?.let { pluralStringResource(MR.plurals.preview_rating_votes, it, count.orEmpty()) }
    val description = listOfNotNull(stringResource(MR.strings.preview_rating_description, value, "10"), votes)
        .joinToString(", ")
    FactChip(Modifier.clearAndSetSemantics { contentDescription = description }) {
        FactIcon(MaterialSymbols.RoundedFilled.Star, MaterialTheme.colorScheme.primary)
        Text(text = value, maxLines = 1)
        count?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

/** The content rating, filled with a colour by age. */
@Composable
private fun ContentRatingFact(rating: String) {
    val colors = MaterialTheme.colorScheme
    val (label, container, content) = when (rating) {
        "Teen" -> Triple(MR.strings.preview_content_teen, colors.secondaryContainer, colors.onSecondaryContainer)
        "Mature" -> Triple(MR.strings.preview_content_mature, colors.errorContainer, colors.onErrorContainer)
        else -> Triple(MR.strings.preview_content_adults, colors.error, colors.onError)
    }
    FactChip(container = container, contentColor = content) {
        Text(text = stringResource(label), maxLines = 1)
    }
}

private class Stat(val icon: ImageVector, val count: Long, val description: PluralsResource)

/** A count with its icon. */
@Composable
private fun StatFact(stat: Stat) {
    val locale = appLocale()
    val text = remember(stat.count, locale) { compactCount(stat.count, locale) }
    val spoken = pluralStringResource(
        stat.description,
        stat.count.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
        text,
    )
    FactChip(Modifier.clearAndSetSemantics { contentDescription = spoken }) {
        FactIcon(stat.icon)
        Text(text = text, maxLines = 1)
    }
}

@Composable
private fun LanguageFact(name: String) {
    FactChip {
        FactIcon(MaterialSymbols.Rounded.Translate)
        Text(text = name, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Links and tracker pages under the expanded description. Display only: nothing for a series without them. */
@Composable
fun PreviewDetails(mangaId: Long) {
    val meta = rememberMangaMeta(mangaId) ?: return
    val trackers = remember(meta.trackers) { meta.shownTrackers }
    if (meta.links.isEmpty() && trackers.isEmpty()) return
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        if (meta.links.isNotEmpty()) ChipRow { meta.links.forEach { LinkChip(it) } }
        if (trackers.isNotEmpty()) ChipRow { trackers.forEach { LinkChip(it) } }
    }
}

@Composable
private fun ChipRow(content: @Composable () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.extraSmall)) {
        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) { content() }
    }
}

/** A chip like Mihon's tag chips, with the edition's language when the source gives one; tap opens the link. */
@Composable
private fun LinkChip(link: MangaMeta.Link) {
    val context = LocalContext.current
    val locale = appLocale()
    val language = remember(link.label, link.language, locale) {
        link.language?.let { tag ->
            val name = languageName(tag, locale)
            name.takeUnless { link.label.contains(it, ignoreCase = true) }
        }
    }
    if (link.url.isEmpty()) {
        StaticChip(link.label)
        return
    }
    SuggestionChip(
        modifier = Modifier.padding(vertical = 4.dp),
        onClick = { context.openInBrowser(link.url) },
        label = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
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
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        maxLines = 1,
                        modifier = Modifier
                            .background(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.shapes.extraSmall)
                            .padding(horizontal = 4.dp, vertical = 1.dp),
                    )
                }
            }
        },
    )
}

/** A chip that does nothing, for a tracker id Neiro has no page for. */
@Composable
private fun StaticChip(text: String) {
    Surface(
        modifier = Modifier.padding(vertical = 4.dp),
        shape = SuggestionChipDefaults.shape,
        border = SuggestionChipDefaults.suggestionChipBorder(enabled = true),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Box(
            modifier = Modifier
                .heightIn(min = 32.dp)
                .padding(horizontal = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Tags that name no single language. */
private val NO_LANGUAGE = setOf("all", "mul", "und", "other", "zxx")
