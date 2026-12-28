package neiro.story

import android.os.SystemClock
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import neiro.data.db.NeiroDb
import neiro.home.HomeChoice
import neiro.place.PlaceReader
import neiro.place.SeriesStand
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.repository.MangaRepository

/**
 * Reads a series while the finger is still on its cover, so its page has it with the first frame. What reads it for good
 * comes right after and has the last word.
 */
@Inject
@SingleIn(AppScope::class)
class SeriesAhead(
    private val mangas: MangaRepository,
    private val chapters: ChapterRepository,
    private val places: PlaceReader,
    private val db: NeiroDb,
) {
    /** [shown] are the chapters without the groups the reader hid, [all] with them. */
    class Read(val manga: Manga, val shown: List<Chapter>, val all: List<Chapter>, val stand: SeriesStand)

    private class Held(val mangaId: Long, val time: Long, val read: Deferred<Read?>)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var press: Job? = null

    @Volatile
    private var held: Held? = null

    /** A finger came down on the cover of [mangaId]. */
    fun pressed(mangaId: Long) {
        press?.cancel()
        press = scope.launch {
            delay(PRESS_MS)
            held = null
            val _ = read(mangaId)
        }
    }

    /** It scrolls: nothing opens. */
    fun moved() {
        press?.cancel()
        press = null
    }

    /** What there is of [mangaId], read now if it wasn't; null if it can't be read. */
    suspend fun of(mangaId: Long): Read? = read(mangaId).await()

    /** The same, but only for a page that is opening: null later, and when nothing was read for it. */
    suspend fun justRead(mangaId: Long): Read? = fresh(mangaId)?.read?.await()

    /**
     * What a page that is opening starts with, if its series is in the library: another one's settings are made first. Over
     * once something changes or the page has been there for long: reading it all again would hold that up on slow devices.
     */
    fun first(mangaId: Long): Flow<Pair<Manga, List<Chapter>>> = flow {
        val read = justRead(mangaId)?.takeIf { it.manga.favorite } ?: return@flow
        emit(read.manga to read.shown)
        withTimeoutOrNull(BUILT_MS) { db.followed("manga", "chapter", "excluded_scanlator").drop(1).first() }
    }

    private fun fresh(mangaId: Long): Held? =
        held?.takeIf { it.mangaId == mangaId && SystemClock.elapsedRealtime() - it.time < FRESH_MS }

    @Synchronized
    private fun read(mangaId: Long): Deferred<Read?> {
        fresh(mangaId)?.let { return it.read }
        val read = scope.async {
            runCatching {
                val manga = mangas.getMangaById(mangaId)
                val all = chapters.getChapterByMangaId(mangaId)
                val hidesGroups = mangas.getExcludedScanlators(mangaId).isNotEmpty()
                val shown = if (hidesGroups) chapters.getChapterByMangaId(mangaId, true) else all
                val stand = SeriesStand.of(places.of(manga, read = shown to all), manga.status in HomeChoice.FINISHED)
                Read(manga, shown, all, stand)
            }.getOrNull()
        }
        val new = Held(mangaId, SystemClock.elapsedRealtime(), read)
        held = new
        // The page has its own by then
        scope.launch {
            delay(FRESH_MS)
            if (held === new) held = null
        }
        return read
    }

    private companion object {
        /** A finger that scrolls has moved by then. */
        const val PRESS_MS = 25L
        const val BUILT_MS = 3000L
        const val FRESH_MS = 3000L
    }
}
