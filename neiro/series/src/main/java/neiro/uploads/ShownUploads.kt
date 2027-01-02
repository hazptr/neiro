package neiro.uploads

import app.cash.sqldelight.db.SqlCursor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapLatest
import logcat.LogPriority
import mihon.core.common.MangaOrdinal
import neiro.data.db.NeiroDb
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ContentAccess
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.domain.updates.model.UpdatesWithRelations
import kotlin.time.Instant

/** What the chapter list shows, for the code that handles chapters outside it: downloads, updates, History. */
class ShownUploads(
    private val settingsOf: (Manga) -> ChapterListFilter.Settings,
    /** Emits at once and whenever the settings of a series may have changed. */
    private val changes: Flow<Unit>,
    private val mangaRepository: MangaRepository,
    private val chapterRepository: ChapterRepository,
    private val db: NeiroDb,
) {

    /** Those of [chapters], all of the series [mangaId], that its list shows; [keepId] always is one. */
    suspend fun only(mangaId: Long, chapters: List<Chapter>, keepId: Long? = null): List<Chapter> {
        if (chapters.isEmpty()) return chapters
        return guarded(chapters) {
            val manga = mangaRepository.getMangaById(mangaId)
            val settings = settingsOf(manga)
            if (!settings.filters) return chapters
            val listed = chapterRepository.getChapterByMangaId(mangaId, applyScanlatorFilter = true)
            val hidden = ChapterListFilter.list(listed, settings, keepId).hidden
            chapters.filterNot { it.id in hidden }
        }
    }

    /** The first of [chapters], all of one series and in reading order, that its list shows. */
    suspend fun next(chapters: List<Chapter>): Chapter? {
        val first = chapters.firstOrNull() ?: return null
        return only(first.mangaId, chapters).firstOrNull()
    }

    /** [chapters] to mark as read or unread: unread goes for a chapter's every upload, or a read one would show. */
    suspend fun marked(read: Boolean, chapters: Array<out Chapter>): List<Chapter> {
        val marked = chapters.toList()
        if (read || marked.isEmpty()) return marked
        return guarded(marked) {
            marked.groupBy { it.mangaId }.flatMap { (mangaId, ofSeries) ->
                val settings = settingsOf(mangaRepository.getMangaById(mangaId))
                if (settings.mode != ChapterUploads.Mode.ONE_PER_CHAPTER) return@flatMap ofSeries
                val listed = chapterRepository.getChapterByMangaId(mangaId, applyScanlatorFilter = true)
                val ids = ofSeries.mapTo(HashSet()) { it.id }
                val copies = SameChapter.cells(listed) { it.url in settings.keptUrls }
                    .filter { cell -> cell.any { it.id in ids } }
                    .flatten()
                    .filter { it.id !in ids }
                ofSeries + copies
            }
        }
    }

    /** How many chapters [uploads] are as their series' lists count them. */
    suspend fun count(uploads: List<Chapter>): Int = guarded(uploads.size) {
        uploads.groupBy { it.mangaId }.entries.sumOf { (mangaId, ofSeries) ->
            val settings = settingsOf(mangaRepository.getMangaById(mangaId))
            if (settings.mode != ChapterUploads.Mode.ONE_PER_CHAPTER) return@sumOf ofSeries.size
            SameChapter.cells(ofSeries) { it.url in settings.keptUrls }.size
        }
    }

    /** [updates] without the uploads their series' lists don't show, again whenever the upload settings change. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun updates(updates: Flow<List<UpdatesWithRelations>>): Flow<List<UpdatesWithRelations>> =
        combine(updates, changes) { items, _ -> items }.mapLatest { items ->
            guarded(items) {
                val hidden = HashSet<Long>()
                val ids = items.mapTo(HashSet()) { it.mangaId }
                val copies = withCopies(ids)
                val settings = settings(ids).filter { (id, settings) -> settings.hidesAny(hasCopies = id in copies) }
                val excluded = mangaRepository.getExcludedScanlatorsByMangaIds(settings.keys.toList())
                val chapters = chapters(settings.keys)
                settings.forEach { (id, settings) ->
                    val left = excluded[id].orEmpty().toHashSet()
                    val listed = chapters[id].orEmpty().filterNot { ChapterUploads.isExcluded(it, left) }
                    hidden += ChapterListFilter.list(listed, settings).hidden
                }
                items.filterNot { it.chapterId in hidden }
            }
        }

    private suspend fun settings(mangaIds: Collection<Long>): Map<Long, ChapterListFilter.Settings> =
        mangaIds.chunked(CHUNK).flatMap {
            db.query(
                "SELECT id, source_id, remote_url, remote_title FROM manga WHERE id IN (${it.joinToString()})",
            ) {
                SERIES.copy(id = getLong(0)!!, source = getLong(1)!!, url = getString(2)!!, title = getString(3)!!)
            }
        }.associate { it.id to settingsOf(it) }

    /**
     * Those of the series [mangaIds] that may have a chapter number that was uploaded more than once: the only ones with
     * copies. SQLite doesn't see that 19a is 19.1, so one with a letter always may.
     */
    suspend fun withCopies(mangaIds: Collection<Long>): Set<Long> = mangaIds.chunked(CHUNK).flatMapTo(HashSet()) {
        db.query(
            """
            SELECT manga_id FROM chapter WHERE manga_id IN (${it.joinToString()})
            GROUP BY manga_id HAVING COUNT(remote_number) > COUNT(DISTINCT CAST(remote_number AS REAL))
                OR MAX(remote_number GLOB '*[a-z]')
            """,
        ) { getLong(0)!! }
    }

    /** The chapters of the series [mangaIds], with only what choosing an upload needs: far cheaper than Mihon's. */
    suspend fun chapters(mangaIds: Collection<Long>): Map<Long, List<Chapter>> = mangaIds.chunked(CHUNK).flatMap {
        val groups = HashMap<String, List<String>>()
        db.query(
            """
            SELECT id, manga_id, remote_url, remote_name, remote_scanlators, remote_volume, remote_number,
                remote_language, remote_order, remote_content_access, remote_unlock_at,
                user_read, user_bookmark, user_last_page_read
            FROM chapter WHERE manga_id IN (${it.joinToString()})
            """,
        ) { chapter { groups.getOrPut(it) { GroupListFormat.decode(it) } } }
    }.groupBy { it.mangaId }

    private fun SqlCursor.chapter(groups: (String) -> List<String>): Chapter = EMPTY.copy(
        id = getLong(0)!!,
        mangaId = getLong(1)!!,
        url = getString(2)!!,
        name = getString(3)!!,
        scanlators = groups(getString(4)!!),
        volume = getString(5)?.let(MangaOrdinal::parse),
        number = getString(6)?.let(MangaOrdinal::parse),
        language = getString(7),
        sourceOrder = getLong(8)!!,
        contentAccess = ContentAccess.of(getLong(9)!!.toInt(), getLong(10)?.let(Instant::fromEpochMilliseconds)),
        read = getLong(11) == 1L,
        bookmark = getLong(12) == 1L,
        lastPageRead = getLong(13)!!.toInt(),
    )

    /** [block], or [otherwise] when it fails: chapters must still download, update and open then. */
    private inline fun <T> guarded(otherwise: T, block: () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        logcat(LogPriority.ERROR, e) { "Shown uploads: failed" }
        otherwise
    }

    private companion object {
        val EMPTY = Chapter.create()
        val SERIES = Manga.create()
        const val CHUNK = 500
    }
}
