package neiro.related

import eu.kanade.domain.manga.model.toSManga
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.SManga
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tachiyomi.domain.manga.model.Manga

/**
 * Related titles kept in memory for the app session. The source's own list per series (and the callback of its last
 * update that fetches it): the series page's row fills it and the sheet reads it, so opening the sheet or the same
 * series again sends no second request; a refresh of the series page drops it. And the first page of each keyword search per series, fetched when the sheet first shows it.
 */
object RelatedTitlesCache {
    private val entries = lruMap<Long>()

    // The related titles callback of each series' last update, called only when the list is wanted
    private val fromUpdates = object : LinkedHashMap<Long, suspend () -> List<SManga>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, suspend () -> List<SManga>>?) =
            size > MAX_ENTRIES
    }
    private val searches = lruMap<Pair<Long, String>>()

    // One request per series even when the row and the sheet ask at once
    private val fetching = Mutex()

    @Synchronized
    fun get(mangaId: Long): List<SManga>? = entries[mangaId]

    @Synchronized
    fun clear(mangaId: Long) {
        entries.remove(mangaId)
    }

    /** Keeps the related titles callback of [mangaId]'s update, for when the list is wanted. */
    @Synchronized
    fun offer(mangaId: Long, related: suspend () -> List<SManga>) {
        fromUpdates[mangaId] = related
    }

    @Synchronized
    private fun fromUpdate(mangaId: Long): (suspend () -> List<SManga>)? = fromUpdates[mangaId]

    @Synchronized
    private fun put(mangaId: Long, titles: List<SManga>) {
        entries[mangaId] = titles
    }

    @Synchronized
    fun getSearch(mangaId: Long, keyword: String): List<SManga>? = searches[mangaId to keyword]

    @Synchronized
    private fun putSearch(mangaId: Long, keyword: String, titles: List<SManga>) {
        searches[mangaId to keyword] = titles
    }

    /** The cached list, or the source's, once per url and without the series itself. Throws what the source throws. */
    suspend fun fetch(source: Source, manga: Manga): List<SManga> {
        get(manga.id)?.let { return it }
        return fetching.withLock {
            get(manga.id) ?: RelatedTitlesSupport.fetchFromSource(source, manga.toSManga(), fromUpdate(manga.id))
                .withoutSeries(manga)
                .also { put(manga.id, it) }
        }
    }

    /** The cached results, or page 1 of the source's search for [keyword], without the series itself. */
    suspend fun search(source: CatalogueSource, manga: Manga, keyword: String): List<SManga> {
        getSearch(manga.id, keyword)?.let { return it }
        return source.getSearchManga(1, keyword, source.getFilterList()).mangas
            .withoutSeries(manga)
            .also { putSearch(manga.id, keyword, it) }
    }

    private fun List<SManga>.withoutSeries(manga: Manga) = distinctBy { it.url }.filter { it.url != manga.url }

    private fun <K> lruMap() = object : LinkedHashMap<K, List<SManga>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, List<SManga>>?) = size > MAX_ENTRIES
    }

    private const val MAX_ENTRIES = 64
}
