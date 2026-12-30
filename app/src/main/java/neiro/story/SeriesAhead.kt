package neiro.story

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import neiro.data.db.NeiroDb
import neiro.home.HomeChoice
import neiro.place.PlaceReader
import neiro.place.SeriesStand
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.repository.MangaRepository
import kotlin.time.Duration.Companion.seconds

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

    /** A [read] and when it is [over]: once anything of it changed, and always after [freshTime]. */
    private class Held(val mangaId: Long, val over: CompletableDeferred<Unit>, val read: Deferred<Read?>)

    /** Replaced by tests. */
    internal var freshTime = 3.seconds

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var held: Held? = null

    /** What there is of [mangaId] now, whatever was read before. */
    suspend fun anew(mangaId: Long): Read? = withContext(Dispatchers.IO) {
        held = null
        of(mangaId)
    }

    /** What there is of [mangaId], read now if it wasn't; null if it can't be read, or not soon. */
    suspend fun of(mangaId: Long): Read? = read(mangaId).get()

    /** The same, but only for a page that is opening: null later, when nothing was read for it, and once it changed. */
    suspend fun justRead(mangaId: Long): Read? {
        val held = fresh(mangaId) ?: return null
        return held.get()?.takeIf { held.over.isActive }
    }

    /**
     * What a page that is opening starts with, if its series is in the library: another one's settings are made first. Goes
     * on until something changes or the page has been there for a while: reading it all again would hold that up on slow devices.
     */
    fun first(mangaId: Long): Flow<Pair<Manga, List<Chapter>>> = flow {
        val held = fresh(mangaId) ?: return@flow
        val read = held.get()?.takeIf { it.manga.favorite } ?: return@flow
        emit(read.manga to read.shown)
        held.over.await()
    }

    private fun fresh(mangaId: Long): Held? = held?.takeIf { it.mangaId == mangaId && it.over.isActive }

    /** Not for long: with only downloads shown, it waits for the list of them. */
    private suspend fun Held.get(): Read? = withTimeoutOrNull(READ_MS) { read.await() }

    @Synchronized
    private fun read(mangaId: Long): Held {
        fresh(mangaId)?.let { return it }
        // Before the read, so no write between them goes unseen
        val over = CompletableDeferred<Unit>()
        val listener = db.onMihonChange("manga", "chapter", "history", "excluded_scanlator") { over.complete(Unit) }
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
        val new = Held(mangaId, over, read)
        held = new
        scope.launch {
            // The page has its own by then
            withTimeoutOrNull(freshTime) { over.await() }
            over.complete(Unit)
            listener.close()
            if (held === new) held = null
        }
        return new
    }

    private companion object {
        const val READ_MS = 1000L
    }
}
