package neiro.uploads

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.launch
import logcat.LogPriority
import neiro.downloads.KeptRow
import neiro.downloads.NotOnSource
import neiro.library.SeriesKey
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.library.model.LibraryManga
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Instant

/**
 * Library counts (unread, read, bookmarked) of the chapters the series screen shows, for titles in "One per
 * chapter" or hiding languages (the database counts every upload, as Mihon's excluded scanlators are the only filter
 * it knows), and without the unread rows a migration brought ([KeptRow.origin]): those are still to match, so a
 * migration never doubles a series' unread count.
 */
object ChapterListCounts {

    /** [library], counted again whenever upload settings change. */
    fun library(library: Flow<List<LibraryManga>>): Flow<List<LibraryManga>> {
        return combine(library, ChapterUploadsPreferences.instance.changes()) { items, _ -> items }
            .mapLatest(::visible)
    }

    /** What a series' counts were made from. While it is equal, they are kept. */
    private data class Basis(
        val counts: ChapterCounts,
        val latestUpload: Instant?,
        val fetchedAt: Instant?,
        val hiddenLanguages: Set<String>,
        val mode: ChapterUploads.Mode,
        val keptUrls: Set<String>,
        val kept: Map<String, KeptRow>?,
    )

    private val cache = ConcurrentHashMap<Long, Pair<Basis, ChapterCounts>>()

    suspend fun visible(library: List<LibraryManga>): List<LibraryManga> {
        return try {
            val kept = keptRows(library)
            val settings = library.associate { it.id to ChapterListFilter.Settings.of(it.manga) }
                .filter { (id, own) -> own.filters || id in kept }
            val bases = library.filter { it.id in settings }.associate { item ->
                val own = settings.getValue(item.id)
                item.id to Basis(
                    counts = ChapterCounts(item.totalChapters, item.readCount, item.bookmarkCount),
                    latestUpload = item.latestUpload,
                    fetchedAt = item.chapterFetchedAt,
                    hiddenLanguages = own.hiddenLanguages,
                    mode = own.mode,
                    keptUrls = own.keptUrls,
                    kept = kept[item.id],
                )
            }
            val changed = bases.filter { (id, basis) -> cache[id]?.first != basis }
            val copies = ShownUploads.withCopies(changed.keys)
            val (count, same) = changed.keys.partition {
                it in copies || it in kept || settings.getValue(it).hiddenLanguages.isNotEmpty()
            }
            same.forEach { cache[it] = changed.getValue(it) to changed.getValue(it).counts }
            // The first count of a large library takes seconds on one core
            coroutineScope {
                count.chunked(CHUNK).forEach { ids ->
                    launch(COUNTING) {
                        val chapters = ShownUploads.chapters(ids)
                        val excluded = ShownUploads.graph.mangaRepository.getExcludedScanlatorsByMangaIds(ids)
                        ids.forEach { id ->
                            val left = excluded[id].orEmpty().toHashSet()
                            val listed = counted(chapters[id].orEmpty(), left, kept[id].orEmpty())
                            cache[id] = changed.getValue(id) to
                                ChapterListFilter.counts(listed, settings.getValue(id))
                        }
                    }
                }
            }
            library.map { item ->
                val counts = if (item.id in bases) cache.getValue(item.id).second else return@map item
                item.copy(totalChapters = counts.total, readCount = counts.read, bookmarkCount = counts.bookmarked)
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
     * migration brought (in [kept], the title's kept rows by URL): those are still to match.
     */
    internal fun counted(all: List<Chapter>, excluded: Set<String>, kept: Map<String, KeptRow>): List<Chapter> =
        all.filterNot { chapter ->
            ChapterUploads.isExcluded(chapter, excluded) || (!chapter.read && kept[chapter.url]?.origin != null)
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

    /** Series read at once, so that a large library's chapters aren't all in memory. */
    private const val CHUNK = 50
    private val COUNTING = Dispatchers.Default.limitedParallelism(4)
}

/** How many chapters a list has, and how many of them are read and bookmarked. */
data class ChapterCounts(val total: Long, val read: Long, val bookmarked: Long)
