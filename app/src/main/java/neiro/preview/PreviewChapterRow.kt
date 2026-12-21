package neiro.preview

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.icerock.moko.resources.PluralsResource
import eu.kanade.presentation.manga.components.DotSeparatorText
import eu.kanade.tachiyomi.ui.manga.ChapterList
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Favorite
import mihon.icons.materialsymbols.rounded.Lock
import mihon.icons.materialsymbols.rounded.Translate
import mihon.icons.materialsymbols.roundedfilled.MusicNote
import mihon.icons.materialsymbols.roundedfilled.Visibility
import neiro.downloads.KeptRow
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ContentAccess
import tachiyomi.domain.manga.model.Manga
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.DISABLED_ALPHA
import tachiyomi.presentation.core.components.material.IconButtonTokens
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource

/** What a chapter row shows of the tachiyomix 1.7 members Mihon stores on the chapter. */
@Immutable
data class ChapterRow(
    /** Locked, or scheduled to unlock later: the source won't serve it yet. */
    val locked: Boolean,
    /** When a scheduled chapter unlocks, epoch milliseconds. */
    val unlocksAt: Long?,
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
) {
    /**
     * [name] led by "Vol.N Ch.M – " from the source's volume and number, unless the name already carries them
     * (or the source set neither).
     */
    @Composable
    fun displayName(name: String): String {
        val volumeText = volume?.let { stringResource(MR.strings.preview_chapter_volume, it) }
        val numberText = number?.let { stringResource(MR.strings.preview_chapter_number, it) }
        return remember(name, volumeText, numberText) {
            chapterDisplayName(name, volume, number, volumeText, numberText)
        }
    }
}

/** See [ChapterRow.displayName]; [volumeText]/[numberText] are the localized "Vol.N"/"Ch.M". */
internal fun chapterDisplayName(
    name: String,
    volume: String?,
    number: String?,
    volumeText: String?,
    numberText: String?,
): String {
    if (number != null && (name.containsNumber(CHAPTER_WORDS, number) || name.containsNumber(number))) return name
    val hasVolume = volume == null || name.containsNumber(VOLUME_WORDS, volume)
    if (number == null && hasVolume) return name
    val prefix = listOfNotNull(volumeText.takeUnless { hasVolume }, numberText).joinToString(" ")
    if (prefix.isEmpty()) return name
    val title = name.trim()
    return if (title.isEmpty()) prefix else "$prefix – $title"
}

private val CHAPTER_WORDS = "ch|chapter|chap|ep|episode|cap|capítulo|capitulo|chapitre|kapitel|bölüm|глава|#"
private val VOLUME_WORDS = "vol|volume|v|tome|tomo|band|том"

/** Whether [this] has [value] as a number after one of [words] (e.g. "Ch.48", "Chapter 048"). */
private fun String.containsNumber(words: String, value: String): Boolean {
    val number = Regex.escape(value.trim())
    return Regex("(?i)(?<!\\p{L})(?:$words)\\.?\\s*0*$number(?!\\d)(?!\\.\\d)").containsMatchIn(this)
}

/**
 * Whether [this] has [value] as a number of its own (e.g. the 48 in "第48話" or "Orbit 48"), where the number was
 * likely read from the name rather than given apart from it.
 */
private fun String.containsNumber(value: String): Boolean {
    val number = Regex.escape(value.trim())
    return Regex("(?<![\\d.])0*$number(?!\\d)(?!\\.\\d)").containsMatchIn(this)
}

/**
 * The row facts of [chapter], one of [manga]'s [chapters] as listed; [kept]: the series' kept rows by URL. The
 * language is named as [manga]'s [ChapterLanguageDisplay] says.
 */
@Composable
fun rememberChapterRow(
    manga: Manga,
    chapter: Chapter,
    chapters: List<ChapterList>,
    kept: Map<String, KeptRow>,
): ChapterRow {
    val languages = remember(chapters, kept) { ChapterLanguages.of(chapters, kept) }
    val display = rememberChapterLanguageDisplay(manga)
    val locale = appLocale()
    val keptRow = kept[chapter.url]
    return remember(chapter, languages, display, locale, keptRow) {
        chapterRow(chapter, System.currentTimeMillis()) { tag ->
            display.label(tag) { languageName(it, locale) }?.takeIf { languages.shows(tag, keptRow != null) }
        }
            .copy(kept = keptRow)
    }
}

/** The row facts of [chapter] at [now] (epoch milliseconds); [languageName] names its language, or null for none. */
internal fun chapterRow(chapter: Chapter, now: Long, languageName: (String) -> String?): ChapterRow {
    val access = chapter.contentAccess
    val unlockAt = (access as? ContentAccess.Scheduled)?.unlockAt?.toEpochMilliseconds()
    return ChapterRow(
        locked = access == ContentAccess.Locked || (unlockAt != null && unlockAt > now),
        unlocksAt = unlockAt?.takeIf { it > now },
        note = chapter.note?.trim()?.takeIf(String::isNotEmpty),
        languageName = languageTag(chapter.language)?.let(languageName),
        volume = knownNumber(chapter.volume),
        number = knownNumber(chapter.number),
        views = chapter.stats.views,
        likes = chapter.stats.likes,
        hasMusic = chapter.hasMusic,
    )
}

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
        private var last: Pair<List<ChapterList>, Map<String, KeptRow>>? = null
        private var languages = ChapterLanguages(emptySet())

        /** Worked out once per list for all its rows. */
        @Synchronized
        fun of(chapters: List<ChapterList>, kept: Map<String, KeptRow>): ChapterLanguages {
            val (lastChapters, lastKept) = last ?: (null to null)
            if (chapters !== lastChapters || kept !== lastKept) {
                val items = chapters.mapNotNull { (it as? ChapterList.Item)?.chapter }
                val listed = items.filter { it.url !in kept }.ifEmpty { items }
                languages =
                    ChapterLanguages(listed.mapNotNullTo(HashSet()) { languageTag(it.language)?.let(::languageKey) })
                last = chapters to kept
            }
            return languages
        }
    }
}

/** Whether the row is dimmed like a read one: read, or locked. */
fun dimChapterRow(read: Boolean, row: ChapterRow?): Boolean = read || row?.locked == true

/** The language chip at the start of the row's second line, when it tells the row apart ([ChapterLanguages]). */
@Composable
fun ChapterLanguageChip(row: ChapterRow?, dimmed: Boolean) {
    val name = row?.languageName ?: return
    Row(
        modifier = Modifier
            .padding(end = 6.dp)
            .alpha(if (dimmed) DISABLED_ALPHA else 1f)
            .background(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.shapes.extraSmall)
            .padding(horizontal = 4.dp, vertical = 1.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val color = MaterialTheme.colorScheme.onSecondaryContainer
        Icon(
            MaterialSymbols.Rounded.Translate,
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(14.dp),
        )
        Text(
            text = name,
            style = MaterialTheme.typography.labelMedium,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * The end of the row's second line: "Not on source" or "From <source>" for a kept row, "Unlocks in 2 days" for a scheduled
 * chapter, then the source's note, e.g. "Premium", then the chapter's views and likes.
 */
@Composable
fun ChapterNote(row: ChapterRow?, leadingDot: Boolean) {
    row ?: return
    val unlocks = row.unlocksAt?.let {
        val time = DateUtils.getRelativeTimeSpanString(it, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
        stringResource(MR.strings.preview_unlocks, time.toString())
    }
    val keptLabel = row.kept?.let { kept ->
        kept.origin?.let { stringResource(MR.strings.neiro_kept_from, it) }
            ?: stringResource(MR.strings.neiro_not_on_source)
    }
    if (keptLabel != null) {
        if (leadingDot) DotSeparatorText()
        Text(
            text = keptLabel,
            color = MaterialTheme.colorScheme.tertiary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    val text = listOfNotNull(unlocks, row.note)
    text.forEachIndexed { index, part ->
        if (leadingDot || keptLabel != null || index > 0) DotSeparatorText()
        Text(text = part, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    if (row.views == null && row.likes == null) return
    if (leadingDot || keptLabel != null || text.isNotEmpty()) DotSeparatorText()
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        row.views?.let { ChapterCount(MaterialSymbols.RoundedFilled.Visibility, it, MR.plurals.preview_stats_views) }
        row.likes?.let { ChapterCount(MaterialSymbols.Rounded.Favorite, it, MR.plurals.preview_stats_likes) }
    }
}

@Composable
private fun ChapterCount(icon: ImageVector, count: Long, description: PluralsResource) {
    val locale = appLocale()
    val text = remember(count, locale) { compactCount(count, locale) }
    val spoken = pluralStringResource(description, count.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), text)
    Row(
        modifier = Modifier.clearAndSetSemantics { contentDescription = spoken },
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = LocalTextStyle.current.color, modifier = Modifier.size(12.dp))
        Text(text = text, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * The row's status icons around the download button ([content]): a music note on a chapter with background music,
 * and a lock in place of the button on a locked chapter, which the source won't serve.
 */
@Composable
fun StatusIconsOr(row: ChapterRow?, modifier: Modifier, content: @Composable () -> Unit) {
    if (row?.hasMusic != true) {
        if (row?.locked == true) ChapterLockIndicator(modifier) else content()
        return
    }
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = MaterialSymbols.RoundedFilled.MusicNote,
            contentDescription = stringResource(MR.strings.preview_music),
            tint = LocalContentColor.current,
            modifier = Modifier.size(20.dp),
        )
        if (row.locked) ChapterLockIndicator(modifier) else content()
    }
}

@Composable
private fun ChapterLockIndicator(modifier: Modifier = Modifier) {
    Box(modifier = modifier.size(IconButtonTokens.StateLayerSize), contentAlignment = Alignment.Center) {
        Icon(
            imageVector = MaterialSymbols.Rounded.Lock,
            contentDescription = stringResource(MR.strings.preview_locked),
            tint = LocalContentColor.current,
            modifier = Modifier.size(26.dp),
        )
    }
}
