package neiro.related

import eu.kanade.domain.manga.model.toSManga
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.SManga
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tachiyomi.domain.manga.model.Manga

/**
 * The source's own related titles per series, kept in memory for the app session: the series page's row fills it and
 * [RelatedTitlesViewModel] reads it, so opening the full list or the same series again sends no second request.
 * A refresh of the series page drops its entry.
 */
object RelatedTitlesCache {
    private val entries = object : LinkedHashMap<Long, List<SManga>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, List<SManga>>?) = size > MAX_ENTRIES
    }

    // One request per series even when the row and the full list ask at once
    private val fetching = Mutex()

    @Synchronized
    fun get(mangaId: Long): List<SManga>? = entries[mangaId]

    @Synchronized
    fun clear(mangaId: Long) {
        entries.remove(mangaId)
    }

    @Synchronized
    private fun put(mangaId: Long, titles: List<SManga>) {
        entries[mangaId] = titles
    }

    /** The cached list, or the source's, once per url and without the series itself. Throws what the source throws. */
    suspend fun fetch(source: Source, manga: Manga): List<SManga> {
        get(manga.id)?.let { return it }
        return fetching.withLock {
            get(manga.id) ?: RelatedTitlesSupport.fetchFromSource(source, manga.toSManga())
                .distinctBy { it.url }
                .filter { it.url != manga.url }
                .also { put(manga.id, it) }
        }
    }

    private const val MAX_ENTRIES = 64
}
