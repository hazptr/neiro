package neiro.preview

import android.icu.text.CompactDecimalFormat
import android.icu.text.CompactDecimalFormat.CompactStyle
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.util.system.copyToClipboard
import eu.kanade.tachiyomi.util.system.openInBrowser
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.DoNotDisturbOn
import mihon.icons.materialsymbols.rounded.EventUpcoming
import mihon.icons.materialsymbols.rounded.KeyboardArrowRight
import mihon.icons.materialsymbols.rounded.Star
import mihon.icons.materialsymbols.rounded.Translate
import mihon.icons.materialsymbols.roundedfilled.Star
import mihon.icons.materialsymbols.roundedfilled.StarHalf
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.secondaryItemAlpha

/** The statuses Mihon's header doesn't know: their icon, or null for the others. */
fun previewStatusIcon(status: Long): ImageVector? = when (status) {
    SManga.DROPPED.toLong() -> MaterialSymbols.Rounded.DoNotDisturbOn
    SManga.UPCOMING.toLong() -> MaterialSymbols.Rounded.EventUpcoming
    else -> null
}

/** The statuses Mihon's header doesn't know: their label, or null for the others. */
@Composable
fun previewStatusText(status: Long): String? = when (status) {
    SManga.DROPPED.toLong() -> stringResource(MR.strings.dropped)
    SManga.UPCOMING.toLong() -> stringResource(MR.strings.preview_status_upcoming)
    else -> null
}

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
 * Rating stars and value, the sexual content chip and, at the end, the series' language: the row between the action
 * buttons and the description. Only for series whose source sets the preview members.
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
    val content = meta.shownSexualContent
    if (rating == null && content == null && language == null) return
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(top = 4.dp),
        horizontalArrangement = if (centered) {
            Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
        } else {
            Arrangement.spacedBy(8.dp)
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        rating?.let { RatingStars(it) }
        content?.let { SexualContentChip(it) }
        if (!centered) Spacer(Modifier.weight(1f))
        language?.let { LanguageLabel(it) }
    }
}

@Composable
private fun RatingStars(rating: MangaMeta.Rating) {
    val locale = appLocale()
    val value = ratingValue(rating.score, locale)
    val votes = rating.votes?.let {
        val count = remember(it, locale) { CompactDecimalFormat.getInstance(locale, CompactStyle.SHORT).format(it) }
        pluralStringResource(MR.plurals.preview_rating_votes, it, count)
    }
    val description = listOfNotNull(stringResource(MR.strings.preview_rating_description, value, "10"), votes)
        .joinToString(", ")
    val halves = ratingHalfStars(rating.score)
    Row(
        modifier = Modifier.clearAndSetSemantics { contentDescription = description },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val tint = MaterialTheme.colorScheme.primary
        repeat(5) { star ->
            val icon = when {
                halves >= star * 2 + 2 -> MaterialSymbols.RoundedFilled.Star
                halves == star * 2 + 1 -> MaterialSymbols.RoundedFilled.StarHalf
                else -> MaterialSymbols.Rounded.Star
            }
            Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(6.dp))
        Text(text = value, style = MaterialTheme.typography.titleSmall, maxLines = 1)
        votes?.let {
            Spacer(Modifier.width(6.dp))
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                modifier = Modifier.secondaryItemAlpha(),
            )
        }
    }
}

/** The sexual content level in a small chip, coloured by how explicit it is. */
@Composable
private fun SexualContentChip(level: String) {
    val colors = MaterialTheme.colorScheme
    val (label, container, content) = when (level) {
        "Suggestive" -> Triple(
            MR.strings.preview_sexual_suggestive,
            colors.secondaryContainer,
            colors.onSecondaryContainer,
        )
        "Sensual" -> Triple(MR.strings.preview_sexual_sensual, colors.tertiaryContainer, colors.onTertiaryContainer)
        "Erotic" -> Triple(MR.strings.preview_sexual_erotic, colors.errorContainer, colors.onErrorContainer)
        "Pornographic" -> Triple(MR.strings.preview_sexual_pornographic, colors.error, colors.onError)
        else -> Triple(MR.strings.preview_sexual_safe, colors.surfaceContainerHigh, colors.onSurfaceVariant)
    }
    Text(
        text = stringResource(label),
        style = MaterialTheme.typography.labelLarge,
        color = content,
        maxLines = 1,
        modifier = Modifier
            .background(container, MaterialTheme.shapes.extraSmall)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

@Composable
private fun LanguageLabel(name: String) {
    Row(
        modifier = Modifier.secondaryItemAlpha(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = MaterialSymbols.Rounded.Translate,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
        )
        Text(text = name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
