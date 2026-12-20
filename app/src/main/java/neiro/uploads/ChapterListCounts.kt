package neiro.uploads

import android.app.Application
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapLatest
import logcat.LogPriority
import mihon.core.metro.metroGraph
import neiro.downloads.KeptRow
import neiro.downloads.NotOnSource
import neiro.series.SeriesKey
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.library.model.LibraryManga
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * Library counts (unread, read, bookmarked) of the chapters the series screen shows, for titles in "One per
 * chapter" (the database counts every upload, as Mihon's excluded scanlators are the only filter it knows), and
 * without the unread rows a migration brought ([KeptRow.origin]) whose number the source lists too, so a migration
 * never doubles a series' unread count.
 */
object ChapterListCounts {

    /** [library], recounted again whenever the global upload settings change. */
    fun library(library: Flow<List<LibraryManga>>): Flow<List<LibraryManga>> {
        val preferences = ChapterUploadsPreferences.instance
        return combine(
            library,
            preferences.mode.changes(),
            preferences.preferredGroups.changes(),
        ) { items, _, _ -> items }
            .mapLatest(::visible)
    }

    suspend fun visible(library: List<LibraryManga>): List<LibraryManga> {
        return try {
            val preferences = ChapterUploadsPreferences.instance
            val onePerChapter = library
                .filter { preferences.effectiveMode(it.manga) == ChapterUploads.Mode.ONE_PER_CHAPTER }
                .mapTo(HashSet()) { it.id }
            val kept = keptRows(library)
            val ids = (onePerChapter + kept.keys).toList()
            if (ids.isEmpty()) return library
            val graph = Injekt.get<Application>().metroGraph<ChapterUploadsGraph>()
            val chapters = graph.chapterRepository.getChaptersByMangaIds(ids)
            val excluded = graph.mangaRepository.getExcludedScanlatorsByMangaIds(ids)
            library.map { item ->
                val all = chapters[item.id] ?: return@map item
                val excludedScanlators = excluded[item.id].orEmpty().toHashSet()
                val counted = counted(all, excludedScanlators, kept[item.id].orEmpty())
                val shown = if (item.id in
                    onePerChapter
                ) {
                    ChapterListFilter.apply(counted, item.manga) { it }
                } else {
                    counted
                }
                item.copy(
                    totalChapters = shown.size.toLong(),
                    readCount = shown.count { it.read }.toLong(),
                    bookmarkCount = shown.count { it.bookmark }.toLong(),
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The library must still show when this fails
            logcat(LogPriority.ERROR, e)
            library
        }
    }

    /**
     * The chapters of [all] the library counts: not hidden by the [excluded] scanlators, and not an unread row a
     * migration brought (in [kept], the title's kept rows by URL) whose number one of the listed chapters has: those
     * are still to merge. A row without such a chapter counts.
     */
    internal fun counted(all: List<Chapter>, excluded: Set<String>, kept: Map<String, KeptRow>): List<Chapter> {
        val listedNumbers = all.filter {
            it.url !in kept && it.isRecognizedNumber
        }.mapTo(HashSet()) { it.chapterNumber }
        return all.filterNot { chapter ->
            ChapterUploads.isExcluded(chapter, excluded) ||
                (
                    !chapter.read && kept[chapter.url]?.origin != null && chapter.isRecognizedNumber &&
                        chapter.chapterNumber in listedNumbers
                    )
        }
    }

    /** The shown kept rows of [library]'s titles that have rows a migration brought, by title id. */
    private suspend fun keptRows(library: List<LibraryManga>): Map<Long, Map<String, KeptRow>> {
        val records = NotOnSource.store.all()
        if (records.isEmpty()) return emptyMap()
        return library.mapNotNull { item ->
            val kept = records[SeriesKey.of(item.manga)].orEmpty().filterValues { it.hidden == null }
            kept.takeIf { rows -> rows.values.any { it.origin != null } }?.let { item.id to it }
        }.toMap()
    }
}
