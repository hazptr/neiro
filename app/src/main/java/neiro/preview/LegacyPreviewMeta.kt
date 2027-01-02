package neiro.preview

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import mihon.core.common.MangaOrdinal
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ChapterStats
import tachiyomi.domain.chapter.model.ChapterThumbnail
import tachiyomi.domain.chapter.model.ContentAccess
import tachiyomi.domain.chapter.service.ChapterRecognition
import tachiyomi.domain.manga.model.ContentRating
import tachiyomi.domain.manga.model.ExternalLink
import tachiyomi.domain.manga.model.ExtraInfo
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaRating
import tachiyomi.domain.manga.model.MangaStats
import tachiyomi.domain.manga.model.MangaTracker
import tachiyomi.domain.manga.model.PreferredReadingMode
import kotlin.time.Instant

/*
 * The tachiyomix 1.7 members as Neiro stored them before Mihon had columns for them: JSON in its own tables
 * (neiro_manga_meta, neiro_chapter_meta) and in backups (BackupManga field 9100). Only read now, to move them into
 * Mihon's fields once ([PreviewStoreMove]) and to restore older backups ([LegacyPreviewBackup]).
 */

@Serializable
internal data class LegacyMangaMeta(
    val altTitles: List<String> = emptyList(),
    val banner: String? = null,
    val language: String? = null,
    val originalLanguage: String? = null,
    /** `SManga.ContentRating` by name. */
    val contentRating: String? = null,
    val rating: Rating? = null,
    /** `SManga.ReadingMode` by name. */
    val readingMode: String? = null,
    /** Tracker ids by `SManga.Tracker` name. */
    val trackers: Map<String, String> = emptyMap(),
    val links: List<Link> = emptyList(),
    val stats: Stats? = null,
    val extraInfo: List<Info> = emptyList(),
) {
    @Serializable
    data class Rating(val score: Int, val votes: Int? = null)

    @Serializable
    data class Stats(val views: Long? = null, val likes: Long? = null, val followers: Long? = null)

    @Serializable
    data class Info(val label: String, val value: String)

    @Serializable
    data class Link(val label: String, val url: String, val language: String? = null)

    val domainContentRating: ContentRating? get() = ContentRating.entries.find { it.name == contentRating }

    val domainRating: MangaRating?
        get() = rating?.let { MangaRating(it.score.coerceIn(0, 100), it.votes?.takeIf { votes -> votes >= 0 }) }

    val domainReadingMode: PreferredReadingMode? get() = PreferredReadingMode.entries.find { it.name == readingMode }

    val domainTrackers: Map<MangaTracker, String>
        get() = trackers.mapNotNull { (name, id) ->
            val tracker = MangaTracker.entries.find { it.name == name } ?: return@mapNotNull null
            id.takeIf(String::isNotBlank)?.let { tracker to it }
        }.toMap()

    val domainLinks: List<ExternalLink> get() = links.map { ExternalLink(it.label, it.url, it.language?.lowercase()) }

    val domainExtraInfo: List<ExtraInfo> get() = extraInfo.map { ExtraInfo(it.label, it.value) }

    val domainStats: MangaStats get() = stats?.let { MangaStats(it.views, it.likes, it.followers) } ?: MangaStats()
}

@Serializable
internal data class LegacyChapterMeta(
    val number: String? = null,
    val volume: String? = null,
    val scanlators: List<String> = emptyList(),
    val language: String? = null,
    /** Open (null), Unlocked, Locked or Scheduled. */
    val access: String? = null,
    /** For Scheduled: when it unlocks, epoch milliseconds. */
    val unlockAt: Long? = null,
    val note: String? = null,
    val thumbnail: Thumbnail? = null,
    val stats: Stats? = null,
    @SerialName("backgroundMusic")
    val hasMusic: Boolean = false,
) {
    @Serializable
    data class Thumbnail(val url: String, val aspectRatio: Double = 1.0)

    @Serializable
    data class Stats(val views: Long? = null, val likes: Long? = null)

    val domainNumber: MangaOrdinal? get() = number?.let(MangaOrdinal::parse)?.takeIf { it.isKnown }

    /**
     * [current] unless it is empty or only what Mihon's migration 22 made of the old number column, the same number
     * rounded to 3 decimals: then this one, as the source gave it.
     */
    fun numberOver(current: MangaOrdinal?): MangaOrdinal? {
        val number = domainNumber ?: return current
        val migrated = number.copy(part = null).value.let(ChapterRecognition::fromDouble)
        return if (current == null || current == migrated) number else current
    }

    /**
     * [current] unless it is empty or only what Mihon's migration 22 made of the old scanlator column, these groups
     * joined into one: then these groups.
     */
    fun scanlatorsOver(current: List<String>): List<String> {
        if (scanlators.isEmpty()) return current
        val migrated = listOf(scanlators.joinToString(", ").trim())
        return if (current.isEmpty() || current == migrated) scanlators else current
    }

    val domainVolume: MangaOrdinal? get() = volume?.let(MangaOrdinal::parse)?.takeIf { it.isKnown }

    /** A Scheduled chapter without its time reads as Locked, as Mihon reads its own column. */
    val domainAccess: ContentAccess
        get() = when (access) {
            "Unlocked" -> ContentAccess.Unlocked

            "Locked" -> ContentAccess.Locked

            "Scheduled" -> unlockAt?.let { ContentAccess.Scheduled(Instant.fromEpochMilliseconds(it)) }
                ?: ContentAccess.Locked

            else -> ContentAccess.Open
        }

    val domainThumbnail: ChapterThumbnail? get() = thumbnail?.let { ChapterThumbnail.of(it.url, it.aspectRatio) }

    val domainStats: ChapterStats get() = stats?.let { ChapterStats(it.views, it.likes) } ?: ChapterStats()
}

/** What a backup's field 9100 holds: the series' facts, and its chapters' by chapter URL. */
@Serializable
internal data class LegacyPreviewEntry(
    val manga: LegacyMangaMeta? = null,
    val chapters: Map<String, LegacyChapterMeta> = emptyMap(),
)

internal val legacyJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
}

/**
 * [manga] with its empty 1.7 fields filled from [legacy]; Mihon's own values are kept. The language also counts as
 * empty while it is [fallbackLanguage], the source's language Mihon's migration put there.
 */
internal fun fillFromLegacy(manga: Manga, legacy: LegacyMangaMeta, fallbackLanguage: String?): Manga = manga.copy(
    altTitles = manga.altTitles.ifEmpty { legacy.altTitles },
    banner = manga.banner ?: legacy.banner,
    language = if (manga.language == null || manga.language == fallbackLanguage) {
        legacy.language?.lowercase() ?: manga.language
    } else {
        manga.language
    },
    originalLanguage = manga.originalLanguage ?: legacy.originalLanguage?.lowercase(),
    contentRating = manga.contentRating ?: legacy.domainContentRating,
    rating = manga.rating ?: legacy.domainRating,
    preferredReadingMode = manga.preferredReadingMode ?: legacy.domainReadingMode,
    externalLinks = manga.externalLinks.ifEmpty { legacy.domainLinks },
    extraInfo = manga.extraInfo.ifEmpty { legacy.domainExtraInfo },
    trackers = manga.trackers.ifEmpty { legacy.domainTrackers },
    stats = manga.stats.takeUnless { it == MangaStats() } ?: legacy.domainStats,
)

/**
 * [chapter] with its empty 1.7 fields filled from [legacy] (null: the chapter had none), Mihon's own values kept. Its
 * language counts as empty while it is [fallbackLanguage], the source's language Mihon's migration gave the series and
 * its chapters; with no language of its own it then follows the series' [mangaLanguage].
 */
internal fun fillFromLegacy(
    chapter: Chapter,
    legacy: LegacyChapterMeta?,
    fallbackLanguage: String?,
    mangaLanguage: String?,
): Chapter {
    val language = if (chapter.language == null || chapter.language == fallbackLanguage) {
        legacy?.language?.lowercase() ?: mangaLanguage ?: chapter.language
    } else {
        chapter.language
    }
    legacy ?: return chapter.copy(language = language)
    return chapter.copy(
        volume = chapter.volume ?: legacy.domainVolume,
        number = legacy.numberOver(chapter.number),
        scanlators = legacy.scanlatorsOver(chapter.scanlators),
        language = language,
        contentAccess = chapter.contentAccess.takeUnless { it == ContentAccess.Open } ?: legacy.domainAccess,
        note = chapter.note ?: legacy.note,
        thumbnail = chapter.thumbnail ?: legacy.domainThumbnail,
        stats = chapter.stats.takeUnless { it == ChapterStats() } ?: legacy.domainStats,
        hasMusic = chapter.hasMusic || legacy.hasMusic,
    )
}
