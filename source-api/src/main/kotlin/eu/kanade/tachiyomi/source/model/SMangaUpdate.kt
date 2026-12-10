package eu.kanade.tachiyomi.source.model

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * A manga's details, chapters and related manga. Each callback runs at most once until it succeeds: later calls
 * return the first result.
 */
@Suppress("UNUSED")
class SMangaUpdate(
    manga: suspend () -> SManga,
    chapters: suspend () -> List<SChapter>,
    related: (suspend () -> List<SManga>)? = null,
) {
    val manga: suspend () -> SManga = once(manga)

    val chapters: suspend () -> List<SChapter> = once(chapters)

    /**
     * Manga related to this one, fetched only when the app asks. `null` when the source doesn't provide related
     * manga; an empty list when it found none.
     *
     * @since tachiyomix 1.7
     */
    val related: (suspend () -> List<SManga>)? = related?.let(::once)

    constructor(
        manga: SManga,
        chapters: List<SChapter>,
        related: List<SManga>? = null,
    ) : this({ manga }, { chapters }, related?.let { list -> suspend { list } })

    constructor(
        manga: SManga,
        chapters: suspend () -> List<SChapter>,
        related: (suspend () -> List<SManga>)? = null,
    ) : this({ manga }, chapters, related)

    /** For extensions built against tachiyomix 1.6. */
    @Deprecated("Use the constructor with related instead", level = DeprecationLevel.HIDDEN)
    constructor(manga: SManga, chapters: List<SChapter>) : this({ manga }, { chapters })

    /** For extensions built against the value getters (tachiyomix 1.6). */
    @Deprecated("Use the suspend API instead", level = DeprecationLevel.HIDDEN)
    @JvmName("getManga")
    fun getMangaLegacy(): SManga = runBlocking { manga() }

    /** For extensions built against the value getters (tachiyomix 1.6). */
    @Deprecated("Use the suspend API instead", level = DeprecationLevel.HIDDEN)
    @JvmName("getChapters")
    fun getChaptersLegacy(): List<SChapter> = runBlocking { chapters() }
}

private object Unset

private fun <T> once(block: suspend () -> T): suspend () -> T {
    val lock = Mutex()
    var result: Any? = Unset
    return {
        lock.withLock {
            if (result === Unset) result = block()
            @Suppress("UNCHECKED_CAST")
            result as T
        }
    }
}
