package neiro.preview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.icerock.moko.resources.PluralsResource
import dev.icerock.moko.resources.StringResource
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.KeyboardArrowRight
import mihon.icons.materialsymbols.rounded.Favorite
import mihon.icons.materialsymbols.rounded.Group
import mihon.icons.materialsymbols.roundedfilled.Favorite
import mihon.icons.materialsymbols.roundedfilled.Visibility
import neiro.look.appLook
import tachiyomi.domain.manga.model.ContentRating
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaStats
import tachiyomi.domain.manga.model.MangaStatus
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/** The status label; null for Unknown, which says nothing. */
@Composable
internal fun statusText(status: MangaStatus): String? = when (status) {
    MangaStatus.Unknown -> null
    MangaStatus.Ongoing -> stringResource(MR.strings.ongoing)
    MangaStatus.Completed -> stringResource(MR.strings.completed)
    MangaStatus.Licensed -> stringResource(MR.strings.licensed)
    MangaStatus.PublishingFinished -> stringResource(MR.strings.publishing_finished)
    MangaStatus.Cancelled -> stringResource(MR.strings.cancelled)
    MangaStatus.OnHiatus -> stringResource(MR.strings.on_hiatus)
    MangaStatus.Dropped -> stringResource(MR.strings.dropped)
    MangaStatus.Upcoming -> stringResource(MR.strings.upcoming)
}

/** The score, for one deciding whether to start [manga]. */
@Composable
internal fun scoreText(manga: Manga): String? {
    val score = manga.shownRating?.score ?: return null
    val locale = appLocale()
    return remember(score, locale) { percent(score, locale) }
}

/** "From Korean": the language [manga] was first in, where its source, in [sourceLanguage], has it in another. */
@Composable
internal fun translatedFrom(manga: Manga, sourceLanguage: String?): String? {
    val original = languageTag(manga.originalLanguage) ?: return null
    val served = languageTag(manga.language) ?: languageTag(sourceLanguage)
    if (served != null && isSameLanguage(served, original)) return null
    // Not from which country: "Korean", not "Korean (South Korea)"
    val tag = original.substringBefore('-')
    val name = languageName(tag, appLocale())
    return if (name == tag) null else stringResource(MR.strings.neiro_from_language, name)
}

internal fun contentRatingLabel(rating: ContentRating): StringResource = when (rating) {
    ContentRating.Everyone -> MR.strings.preview_content_everyone
    ContentRating.Teen -> MR.strings.preview_content_teen
    ContentRating.Mature -> MR.strings.preview_content_mature
    ContentRating.Adults -> MR.strings.preview_content_adults
}

internal class StatItem(
    val icon: ImageVector,
    val count: Long,
    val spoken: PluralsResource,
    val label: StringResource,
)

/** Views, likes and followers, those there are any of, in that order. */
internal fun statItems(stats: MangaStats): List<StatItem> = listOfNotNull(
    stats.views?.takeIf { it > 0 }?.let {
        StatItem(
            MaterialSymbols.RoundedFilled.Visibility,
            it,
            MR.plurals.preview_stats_views,
            MR.strings.preview_views,
        )
    },
    stats.likes?.takeIf { it > 0 }?.let {
        StatItem(MaterialSymbols.Rounded.Favorite, it, MR.plurals.preview_stats_likes, MR.strings.preview_likes)
    },
    stats.followers?.takeIf { it > 0 }?.let {
        StatItem(
            MaterialSymbols.Rounded.Group,
            it,
            MR.plurals.preview_stats_followers,
            MR.strings.preview_followers,
        )
    },
)

/** The rounded tonal row the Details and related-titles rows share: [leading], [label], a chevron. */
@Composable
internal fun TonalRow(
    onClick: () -> Unit,
    leading: @Composable () -> Unit,
    label: String,
    modifier: Modifier = Modifier,
) {
    if (appLook.seriesLink(label, onClick, modifier)) return
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(top = 8.dp),
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 48.dp)
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            leading()
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                MaterialSymbols.AutoMirroredRounded.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/**
 * The first of [names] and how many more there are, "Nila Harrow +2": some sources list a whole studio. Two stay as they
 * are, they may be one name ("Harrow, Nila").
 */
internal fun firstOf(names: String): String? {
    val all = names.split(',').map(String::trim).filter(String::isNotEmpty).distinct()
    return if (all.size > 2) "${all.first()} +${all.size - 1}" else names.trim().trim(',').trim().ifEmpty { null }
}
