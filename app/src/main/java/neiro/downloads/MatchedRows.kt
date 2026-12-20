package neiro.downloads

import logcat.LogPriority
import neiro.series.SeriesKey
import tachiyomi.core.common.util.system.logcat

/**
 * Migrated rows the Match tool put onto the chapters their series lists: once a row's download is placed under its
 * chapter's name, the row hands that chapter its read state, bookmark, progress and history ([NotOnSource.carry], as a
 * refresh merge does) and goes, with its record. Run by the move journal for each placed match, right after its rename
 * or in the recovery after the app stopped part way, in the transaction that marks the entry done.
 */
object MatchedRows {

    /**
     * Merges [matches] in [series] ([MatchSink]), in one transaction: a row already gone is skipped. A chapter the
     * source stopped listing meanwhile still takes the row when it stayed as a kept row (its file was indexed); one
     * that left the database leaves the row in place, owning the file under the chapter's name ([KeptRow.file]), so
     * it shows as unmatched again. [restored] (the journal's index entry was lost): only when [folder] is the series'
     * download folder. True when done or there is nothing to do.
     */
    suspend fun match(series: SeriesRef, folder: String, matches: List<MatchedFile>, restored: Boolean): Boolean {
        if (matches.isEmpty()) return true
        val graph = NotOnSource.graph()
        val manga = graph.mangaRepository.getMangaByUrlAndSourceId(series.url, series.sourceId) ?: run {
            logcat(LogPriority.WARN) { "Rows not matched: the series ${series.url} is gone" }
            return true
        }
        if (restored) {
            val dir = graph.downloadProvider.findMangaDir(manga.title, graph.sourceManager.getOrStub(manga.source))
            if (dir?.uri?.toString() != folder) {
                logcat(LogPriority.WARN) { "Rows of ${manga.title} not matched: the journal isn't in its folder" }
                return true
            }
        }
        val store = graph.keptChapters
        val key = SeriesKey.of(manga)
        val (merged, kept) = store.transaction {
            val records = store.of(key)
            val chapters = graph.chapterRepository.getChapterByMangaId(manga.id).associateBy { it.url }
            val owning = HashMap<String, String>()
            val rows = matches.mapNotNull { (match, file) ->
                val row = chapters[match.row]?.takeIf { records[match.row]?.origin != null } ?: return@mapNotNull null
                // A migrated row is never a target; a not-on-source one is the chapter, kept with its file
                val onto = chapters[match.chapter]?.takeIf { records[it.url]?.origin == null } ?: run {
                    logcat(LogPriority.WARN) { "Row ${row.name} of ${manga.title} kept: its chapter is gone" }
                    owning[row.url] = file
                    return@mapNotNull null
                }
                NotOnSource.carry(manga, row, onto, graph)
                row
            }
            if (rows.isEmpty() && owning.isEmpty()) return@transaction 0 to 0
            val urls = rows.mapTo(HashSet()) { it.url }
            store.update(key) { stored ->
                (stored - urls).mapValues { (url, record) -> owning[url]?.let { record.copy(file = it) } ?: record }
            }
            // The repository has no other call that deletes rows
            if (rows.isNotEmpty()) {
                graph.chapterRepository.updateFromRemote(rows.map { it.id }, emptyList(), emptyList())
            }
            rows.size to owning.size
        }
        logcat(LogPriority.INFO) { "Matched $merged rows of ${manga.title}" + if (kept > 0) ", $kept kept" else "" }
        return true
    }
}
