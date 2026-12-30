package neiro.uploads

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.launch
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.repository.MangaRepository
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Instant

/**
 * Library counts (unread, read, bookmarked) of the chapters the series screen shows, for titles in "One per
 * chapter" or hiding languages (the database counts every upload, as Mihon's excluded scanlators are the only filter
 * it knows), and without the unread rows a migration brought: those are still to match, so a migration never doubles a
 * series' unread count.
 */
class ChapterListCounts(
    private val settingsOf: suspend (List<Manga>) -> Map<Long, ChapterListFilter.Settings>,
    /** Emits at once and whenever the settings of a series may have changed. */
    private val changes: Flow<Unit>,
    private val shown: ShownUploads,
    private val mangas: MangaRepository,
    dispatcher: CoroutineDispatcher,
) {

    /** [library], counted again whenever upload settings change. */
    fun library(library: Flow<List<LibraryManga>>): Flow<List<LibraryManga>> =
        combine(library, changes) { items, _ -> items }
            .mapLatest(::visible)

    /** What a series' counts were made from. While it is equal, they are kept. */
    private data class Basis(
        val counts: ChapterCounts,
        val latestUpload: Instant?,
        val fetchedAt: Instant?,
        val hiddenLanguages: Set<String>,
        val mode: ChapterUploads.Mode,
        val keptUrls: Set<String>,
        val unmatched: Set<String>,
    )

    private val counting = dispatcher.limitedParallelism(4)
    private val cache = ConcurrentHashMap<Long, Pair<Basis, ChapterCounts>>()

    suspend fun visible(library: List<LibraryManga>): List<LibraryManga> {
        return try {
            val settings = settingsOf(library.map { it.manga })
                .filterValues { it.filters || it.unmatched.isNotEmpty() }
            val bases = library.filter { it.id in settings }.associate { item ->
                val own = settings.getValue(item.id)
                item.id to Basis(
                    counts = ChapterCounts(item.totalChapters, item.readCount, item.bookmarkCount),
                    latestUpload = item.latestUpload,
                    fetchedAt = item.chapterFetchedAt,
                    hiddenLanguages = own.hiddenLanguages,
                    mode = own.mode,
                    keptUrls = own.keptUrls,
                    unmatched = own.unmatched,
                )
            }
            val changed = bases.filter { (id, basis) -> cache[id]?.first != basis }
            val copies = shown.withCopies(changed.keys)
            val (count, same) = changed.keys.partition {
                it in copies || settings.getValue(it).run { unmatched.isNotEmpty() || hiddenLanguages.isNotEmpty() }
            }
            same.forEach { cache[it] = changed.getValue(it) to changed.getValue(it).counts }
            // The first count of a large library takes seconds on one core
            coroutineScope {
                count.chunked(CHUNK).forEach { ids ->
                    launch(counting) {
                        val chapters = shown.chapters(ids)
                        val excluded = mangas.getExcludedScanlatorsByMangaIds(ids)
                        ids.forEach { id ->
                            val left = excluded[id].orEmpty().toHashSet()
                            val listed = chapters[id].orEmpty().filterNot { ChapterUploads.isExcluded(it, left) }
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

    private companion object {
        /** Series read at once, so that a large library's chapters aren't all in memory. */
        const val CHUNK = 50
    }
}
