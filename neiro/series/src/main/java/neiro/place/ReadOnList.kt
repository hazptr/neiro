package neiro.place

import androidx.compose.runtime.Immutable
import neiro.chapters.chapterNumber
import neiro.chapters.isRecognizedNumber
import neiro.downloads.ChapterIdentity
import neiro.library.ContinueChapter
import neiro.uploads.SameChapter
import tachiyomi.domain.chapter.model.Chapter
import kotlin.time.Instant

/** What the list on [tracker] has of a series: read to [chapter] and [volume], of so many [chapters], 0 when unknown. */
data class ListSays(val tracker: String, val chapter: Double, val volume: Double = 0.0, val chapters: Long = 0)

/** The list on [tracker] has a series read to chapter [to], further than here. */
@Immutable
data class ReadOnList(
    val tracker: String,
    val to: Double,
    /** The first number of [chapters]. */
    val from: Double,
    /** The unread ones up to [to], from where the user is here. */
    val chapters: List<Chapter>,
) {
    companion object {
        /**
         * Whether one of [lists] is further than [facts] are at [now], and reading goes on here after it. Null too up to the
         * number the user [wavedOff], and wherever the list may mean other chapters by its numbers than the source does.
         */
        fun of(lists: List<ListSays>, facts: StandFacts, wavedOff: Double?, now: Instant): ReadOnList? {
            val list = lists.maxByOrNull { it.chapter } ?: return null
            if (list.chapter <= 0 || list.chapter <= (wavedOff ?: 0.0)) return null
            val through = ReadThrough.of(facts, now)
            // With that one read here the list isn't further: what is unread before it was skipped
            if (through.all.any { it.read && it.isRecognizedNumber && it.chapterNumber >= list.chapter }) return null
            val start = firstUnread(through) ?: return null
            if (countsOtherwise(list, through.shown)) return null
            val rest = through.shown.dropWhile { it.id != start.id }
            val upTo = rest.takeWhile { !it.isRecognizedNumber || it.chapterNumber <= list.chapter }
            val isClear = upTo.any { it.chapterNumber == list.chapter } &&
                rest.drop(upTo.size).none { it.isRecognizedNumber && it.chapterNumber <= list.chapter }
            if (!isClear) return null
            // What stands without a number behind the last one may as well be after it
            val unread = upTo.dropLastWhile { !it.isRecognizedNumber }.filter { !it.read }
            val from = unread.firstOrNull { it.isRecognizedNumber }?.chapterNumber ?: return null
            if (!goesOnAfter(unread, facts, now)) return null
            return ReadOnList(list.tracker, list.chapter, from, unread)
        }

        private fun firstUnread(through: ReadThrough): Chapter? {
            val anchor = Place.of(through).anchor ?: return through.shown.firstOrNull { !it.read }
            return ContinueChapter.of(through.shown, through.all, anchor.id, anchor.chapterNumber)
        }

        /** Whether there is a chapter to read next once [chapters] are read. */
        private fun goesOnAfter(chapters: List<Chapter>, facts: StandFacts, now: Instant): Boolean {
            val ids = chapters.mapTo(HashSet()) { it.id }
            fun List<Chapter>.marked() = map { if (it.id in ids) it.copy(read = true) else it }
            val after = StandFacts(
                manga = facts.manga,
                listed = facts.listed.marked(),
                all = facts.all.marked(),
                marks = facts.marks,
                settings = facts.settings,
                downloaded = facts.downloaded,
                onlyDownloaded = facts.onlyDownloaded,
            )
            return SeriesStand.of(after.place(ReadThrough.of(after, now)), after.manga.status).goesOn != null
        }

        /** Whether [list] or [shown] may count volumes, [list] a season or another edition, or [shown] starts over. */
        private fun countsOtherwise(list: ListSays, shown: List<Chapter>): Boolean {
            val numbered = SameChapter.cells(shown).map { it.first() }.filter { it.isRecognizedNumber }
            val numbers = numbered.map { it.chapterNumber }
            // Most of them, as chapter 1 of volume 1 is nothing unusual
            val volumes = numbered.count { ChapterIdentity.volumeOf(it)?.toDoubleOrNull() == it.chapterNumber }
            val isFar = list.chapters > 0 && (numbers.maxOrNull() ?: 0.0) > list.chapters * 1.5 + 3
            return isFar || volumes * 2 > numbered.size || (list.chapter > 1 && list.volume >= list.chapter) ||
                numbers.size - numbers.distinct().size > EXTRAS
        }

        /** So many chapters may have the number of another without being a second season: an extra, a new version. */
        private const val EXTRAS = 2
    }
}
