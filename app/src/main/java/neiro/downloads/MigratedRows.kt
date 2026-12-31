package neiro.downloads

import logcat.LogPriority
import neiro.details.sourceTitle
import neiro.library.SeriesKey
import neiro.preview.languageTag
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga

/**
 * Kept rows a migration brings onto a series: downloads of the old entry that aren't exactly one of the new entry's
 * chapters move into its folder under the name only their own row gives ([ownFileName]) and become rows of their own,
 * labelled with the old source ([KeptRow.origin]), with their read state, bookmark, progress and dates. From then on
 * they are kept rows like any other: a refresh keeps them, and merges one onto its chapter once the source lists it
 * exactly and without a download.
 *
 * Each row travels in its download's move journal ([MovedRow]) and is added by [addRows] once the journal finds its
 * file in place, during the move or in the recovery after the app stopped part way.
 */
object MigratedRows {

    /**
     * Adds [rows] to [series] ([RowSink]): for each url without a row, its row and its record, in one transaction; a
     * url that has a row already keeps it, and gets a record unless it has one. [restored] (the journal's index entry
     * was lost): only urls with neither a row nor a record, and only when [folder] is the series' download folder.
     * True when done, or when there is nothing to do; false to try again later.
     */
    suspend fun addRows(series: SeriesRef, folder: String, rows: List<MovedRow>, restored: Boolean): Boolean {
        if (rows.isEmpty()) return true
        val graph = NotOnSource.graph()
        val manga = seriesFor(series, folder, restored) ?: return true
        val store = graph.keptChapters
        val added = store.transaction {
            val records = store.of(SeriesKey.of(manga))
            val inDatabase = graph.chapterRepository.getChapterByMangaId(manga.id).mapTo(HashSet()) { it.url }
            val due = if (restored) rows.filter { it.url !in records && it.url !in inDatabase } else rows
            if (due.isEmpty()) return@transaction 0
            store.update(SeriesKey.of(manga)) { stored ->
                stored + due.filter { it.url !in stored }.associate { it.url to KeptRow(origin = it.origin) }
            }
            val newRows = due.filter { it.url !in inDatabase }.map { it.chapter.chapter(manga.id, it.url) }
            if (newRows.isNotEmpty()) graph.chapterRepository.updateFromRemote(emptyList(), newRows, emptyList())
            newRows.size
        }
        logcat(LogPriority.INFO) { "Added $added migrated rows to ${manga.title}" }
        return true
    }

    /**
     * The series a journal's rows go to, null when it's gone; for a [restored] journal also when [folder], where the
     * journal is, isn't its download folder.
     */
    internal suspend fun seriesFor(series: SeriesRef, folder: String, restored: Boolean): Manga? {
        val graph = NotOnSource.graph()
        val manga = graph.mangaRepository.getMangaByUrlAndSourceId(series.url, series.sourceId)
        val here = manga != null && (
            !restored || graph.downloadProvider
                .findMangaDir(manga.sourceTitle, graph.sourceManager.getOrStub(manga.source))?.uri?.toString() == folder
            )
        if (!here) {
            logcat(LogPriority.WARN) {
                "Rows of ${series.url} left out: " +
                    if (manga == null) "it's gone" else "the journal isn't in its folder"
            }
        }
        return manga.takeIf { here }
    }

    /**
     * [old], a download of another entry, as a row of [mangaId]: its name, groups, number, volume and dates, its read
     * state, bookmark and progress when the migration takes them ([chapterState], the Chapters option), its language, else
     * [oldLanguage] (none when neither names one language), at [url] and [sourceOrder].
     */
    fun row(
        old: Chapter,
        mangaId: Long,
        url: String,
        sourceOrder: Long,
        oldLanguage: String?,
        chapterState: Boolean,
    ): Chapter {
        val state = if (chapterState) old else old.copy(read = false, bookmark = false, lastPageRead = 0)
        return HiddenRow.of(
            state.copy(
                sourceOrder = sourceOrder,
                language =
                languageTag(old.language) ?: languageTag(oldLanguage),
            ),
        )
            .chapter(mangaId, url)
    }

    /**
     * The URL each of [olds] takes as a row on a series whose rows have [taken] URLs: its own with a suffix of
     * [sourceId] (and another when that is taken too), a URL no source lists, so a chapter the new source lists later
     * under the old URL is a chapter of its own and takes the row's file only as its exact chapter ([ChapterIdentity]).
     */
    fun urls(olds: List<Chapter>, taken: Collection<String>, sourceId: Long): Map<Long, String> {
        val used = taken.toHashSet()
        return olds.associate { old ->
            val url = rowUrls(old, sourceId).first { it !in used }
            used += url
            old.id to url
        }
    }

    /** The URLs among [taken] that earlier migrations from [sourceId] gave [old] as a row ([urls]). */
    fun earlier(old: Chapter, taken: Set<String>, sourceId: Long): List<String> =
        rowUrls(old, sourceId).takeWhile { it in taken }.toList()

    private fun rowUrls(old: Chapter, sourceId: Long) =
        generateSequence("${old.url}#$sourceId") { previous -> "$previous#$sourceId" }
}
