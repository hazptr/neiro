package neiro.preview

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import dev.icerock.moko.resources.PluralsResource
import eu.kanade.tachiyomi.ui.manga.ChapterList
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Favorite
import mihon.icons.materialsymbols.roundedfilled.Visibility
import neiro.downloads.KeptRow
import neiro.look.appLocale
import neiro.look.localDigits
import neiro.uploads.ChapterCopies
import neiro.uploads.SeriesUploads
import neiro.uploads.isReadable
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ContentAccess
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaCover
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** What a chapter row shows of the tachiyomix 1.7 members Mihon stores on the chapter. */
@Immutable
data class ChapterRow(
    /** Locked, or scheduled to unlock later: the source won't serve it yet. */
    val locked: Boolean,
    /** When a scheduled chapter unlocks, epoch milliseconds. */
    val unlocksAt: Long?,
    /** Whether its date is worth showing; not the one [isDatedByApp] made up for a chapter still to come. */
    val isDated: Boolean,
    val note: String?,
    /** The chapter's language, only when it tells the row apart ([ChapterLanguages]). */
    val languageName: String?,
    val volume: String?,
    val number: String?,
    val views: Long?,
    val likes: Long?,
    /** The chapter has background music. */
    val hasMusic: Boolean,
    /** A kept row: downloaded, and its source doesn't list it (gone from it, or a migration brought it). */
    val kept: KeptRow? = null,
    /** The series' cover, for its colour; null where the row doesn't take it. */
    val cover: MangaCover? = null,
    /** The chapter that reading goes on with, and how much of it is read. */
    val isHere: Boolean = false,
    val share: Float = 0f,
    /** Whether the chapters listed right above and below it are read; null where there is none, or some are missing. */
    val readAbove: Boolean? = null,
    val readBelow: Boolean? = null,
    /** The line that ties it to them is at its end. */
    val isRailAtEnd: Boolean = false,
    /** The other uploads of the chapter, which the row stands for. */
    val uploads: SeriesUploads? = null,
    /** The chapter's id. */
    val id: Long = -1,
    /** Whether they are listed under it, and what turns that. */
    val isOpen: Boolean = false,
    val onUploads: () -> Unit = {},
    /** Whether the upload shown is one the reader picked. */
    val isPicked: Boolean = false,
    val credit: GroupCredit = GroupCredit.NAMED,
)

/** Whether a row names its groups: where they aren't the usual one, or as the [ONLY] ones that have the chapter. */
enum class GroupCredit { NONE, NAMED, ONLY }

private val VOLUME_WORDS = "vol|volume|v|tome|tomo|band|том"

/** Whether [this] names the volume [value] (e.g. "Vol.4", "Volume 04"). */
private fun String.namesVolume(value: String): Boolean {
    val number = Regex.escape(value.trim())
    return Regex("(?i)(?<!\\p{L})(?:$VOLUME_WORDS)\\.?\\s*0*$number(?!\\d)(?!\\.\\d)").containsMatchIn(this)
}

/**
 * The row facts of [item], a chapter of [manga], its language named as [display] says where [languages] tell rows
 * apart; [keptRow] when it is a kept one.
 */
@Composable
internal fun rememberChapterRow(
    manga: Manga,
    item: ChapterList.Item,
    languages: ChapterLanguages,
    display: ChapterLanguageDisplay,
    keptRow: KeptRow?,
): ChapterRow {
    val chapter = item.chapter
    val locale = appLocale()
    return remember(chapter, item.others, languages, display, locale, keptRow, manga) {
        chapterRow(chapter, System.currentTimeMillis()) { tag ->
            display.label(tag) { languageName(it, locale) }?.takeIf { languages.shows(tag, keptRow != null) }
        }
            .copy(
                kept = keptRow,
                uploads = item.others.ifEmpty { null }?.let { SeriesUploads(manga, ChapterCopies(chapter, it)) },
            )
    }
}

/** The row facts of [chapter] at [now] (epoch milliseconds); [languageName] names its language, or null for none. */
internal fun chapterRow(chapter: Chapter, now: Long, languageName: (String) -> String?): ChapterRow {
    val unlockAt = (chapter.contentAccess as? ContentAccess.Scheduled)?.unlockAt?.toEpochMilliseconds()
    val unlocksAt = unlockAt?.takeIf { it > now }
    return ChapterRow(
        locked = !chapter.isReadable(Instant.fromEpochMilliseconds(now)),
        unlocksAt = unlocksAt,
        isDated = unlocksAt == null || !chapter.isDatedByApp,
        note = chapter.note?.trim()?.takeIf(String::isNotEmpty),
        languageName = languageTag(chapter.language)?.let(languageName),
        volume = knownNumber(chapter.volume),
        number = knownNumber(chapter.number),
        views = chapter.stats.views?.takeIf { it > 0 },
        likes = chapter.stats.likes?.takeIf { it > 0 },
        hasMusic = chapter.hasMusic,
        id = chapter.id,
    )
}

/** Its source gave no date, so Mihon took the time it was first listed (`SyncChaptersWithSource`). */
private val Chapter.isDatedByApp: Boolean
    get() = dateUpload?.let { dateFetch - it in Duration.ZERO..1.minutes } ?: false

/**
 * The languages of a series' chapters, from its source's chapters (its kept rows when it has no others): each row
 * shows its language when those come in more than one, and a kept row also when its own is none of them.
 */
@Immutable
internal class ChapterLanguages private constructor(private val listed: Set<String>) {
    private val mixed = listed.size > 1

    /** Whether a row in language [tag] shows it; [kept]: the row is a kept row. */
    fun shows(tag: String, kept: Boolean): Boolean = mixed || (kept && languageKey(tag) !in listed)

    companion object {
        fun of(chapters: List<ChapterList>, kept: Map<String, KeptRow>): ChapterLanguages {
            val items = chapters.mapNotNull { (it as? ChapterList.Item)?.chapter }
            val listed = items.filter { it.url !in kept }.ifEmpty { items }
            return ChapterLanguages(listed.mapNotNullTo(HashSet()) { languageTag(it.language)?.let(::languageKey) })
        }
    }
}

/**
 * What [row]'s small line says, besides who uploaded it: where a kept row is from, when it unlocks, its [date], its
 * language, and its volume where the [title] has none.
 */
@Composable
internal fun rowFacts(row: ChapterRow, title: String, date: String?): List<String> = listOfNotNull(
    row.kept?.let { kept ->
        kept.origin?.let { stringResource(MR.strings.neiro_kept_from, it) }
            ?: stringResource(MR.strings.neiro_not_on_source)
    },
    row.unlocksAt?.let {
        stringResource(MR.strings.preview_unlocks, timeUntil(it, System.currentTimeMillis(), appLocale()))
    },
    date,
    row.languageName,
    row.volume?.takeUnless { title.namesVolume(it) }
        ?.let { if (it.first().isDigit()) stringResource(MR.strings.preview_chapter_volume, it.localDigits()) else it },
)

/** The chapter's views and likes, where the source has them. */
@Composable
internal fun ChapterCounts(row: ChapterRow, color: Color) {
    row.views?.let { ChapterCount(MaterialSymbols.RoundedFilled.Visibility, it, MR.plurals.preview_stats_views, color) }
    row.likes?.let { ChapterCount(MaterialSymbols.Rounded.Favorite, it, MR.plurals.preview_stats_likes, color) }
}

@Composable
private fun ChapterCount(icon: ImageVector, count: Long, description: PluralsResource, color: Color) {
    val locale = appLocale()
    val text = remember(count, locale) { compactCount(count, locale) }
    val spoken = pluralStringResource(description, count.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), text)
    Row(
        modifier = Modifier.padding(end = 8.dp).clearAndSetSemantics { contentDescription = spoken },
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(12.dp))
        Text(text, color = color, style = MaterialTheme.typography.bodySmall, maxLines = 1)
    }
}
