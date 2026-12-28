package neiro.story

import android.os.SystemClock
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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
            read(mangaId)
        }
    }

    /** It scrolls: nothing opens. */
    fun moved() {
        press?.cancel()
        press = null
    }

    /** What there is of [mangaId], read now if it wasn't; null if it can't be read. */
    suspend fun of(mangaId: Long): Read? = read(mangaId).await()

    @Synchronized
    private fun read(mangaId: Long): Deferred<Read?> {
        val now = SystemClock.elapsedRealtime()
        held?.takeIf { it.mangaId == mangaId && now - it.time < FRESH_MS }?.let { return it.read }
        val read = scope.async(start = CoroutineStart.LAZY) {
            runCatching {
                val manga = mangas.getMangaById(mangaId)
                val all = chapters.getChapterByMangaId(mangaId)
                val hidesGroups = mangas.getExcludedScanlators(mangaId).isNotEmpty()
                val shown = if (hidesGroups) chapters.getChapterByMangaId(mangaId, true) else all
                val stand = SeriesStand.of(places.of(manga, read = shown to all), manga.status in HomeChoice.FINISHED)
                Read(manga, shown, all, stand)
            }.getOrNull()
        }
        val new = Held(mangaId, now, read)
        held = new
        read.start()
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
        const val FRESH_MS = 1000L
    }
}
