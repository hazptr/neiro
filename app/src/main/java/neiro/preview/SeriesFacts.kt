package neiro.preview

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import dev.icerock.moko.resources.StringResource
import neiro.look.appLocale
import neiro.look.grouped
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

internal class StatItem(val count: Long, val label: StringResource)

/** Views, likes and followers, those there are any of, in that order. */
internal fun statItems(stats: MangaStats): List<StatItem> = listOf(
    stats.views to MR.strings.preview_views,
    stats.likes to MR.strings.preview_likes,
    stats.followers to MR.strings.preview_followers,
).mapNotNull { (count, label) -> count?.takeIf { it > 0 }?.let { StatItem(it, label) } }

/**
 * The first of [names] and how many more there are, "Nila Harrow +2": some sources list a whole studio. Two stay as they
 * are, they may be one name ("Harrow, Nila").
 */
internal fun firstOf(names: String): String? {
    val all = names.split(',').map(String::trim).filter(String::isNotEmpty).distinct()
    return if (all.size >
        2
    ) {
        "${all.first()} +${grouped(all.size - 1)}"
    } else {
        names.trim().trim(',').trim().ifEmpty { null }
    }
}
