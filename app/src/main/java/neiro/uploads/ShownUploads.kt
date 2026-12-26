package neiro.uploads

import android.app.Application
import app.cash.sqldelight.db.SqlCursor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapLatest
import logcat.LogPriority
import mihon.core.metro.metroGraph
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ContentAccess
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.updates.model.UpdatesWithRelations
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.time.Instant

/** What the chapter list shows, for the code that handles chapters outside it: downloads, updates, History. */
object ShownUploads {

    internal val graph: ChapterUploadsGraph by lazy {
        Injekt.get<Application>().metroGraph<ChapterUploadsGraph>()
    }

    /** Those of [chapters], all of the series [mangaId], that its list shows; [keepId] always is one. */
    suspend fun only(mangaId: Long, chapters: List<Chapter>, keepId: Long? = null): List<Chapter> {
        if (chapters.isEmpty()) return chapters
        return guarded(chapters) {
            val manga = graph.mangaRepository.getMangaById(mangaId)
            val settings = ChapterListFilter.Settings.of(manga)
            if (!settings.filters) return chapters
            val listed = graph.chapterRepository.getChapterByMangaId(mangaId, applyScanlatorFilter = true)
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
                val settings = ChapterListFilter.Settings.of(graph.mangaRepository.getMangaById(mangaId))
                if (settings.mode != ChapterUploads.Mode.ONE_PER_CHAPTER) return@flatMap ofSeries
                val listed = graph.chapterRepository.getChapterByMangaId(mangaId, applyScanlatorFilter = true)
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
            val settings = ChapterListFilter.Settings.of(graph.mangaRepository.getMangaById(mangaId))
            if (settings.mode != ChapterUploads.Mode.ONE_PER_CHAPTER) return@sumOf ofSeries.size
            SameChapter.cells(ofSeries) { it.url in settings.keptUrls }.size
        }
    }

    /** [updates] without the uploads their series' lists don't show, again whenever the upload settings change. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun updates(updates: Flow<List<UpdatesWithRelations>>): Flow<List<UpdatesWithRelations>> =
        combine(updates, ChapterUploadsPreferences.instance.changes()) { items, _ -> items }.mapLatest { items ->
            guarded(items) {
                val hidden = HashSet<Long>()
                val ids = items.mapTo(HashSet()) { it.mangaId }
                val copies = withCopies(ids)
                val settings = settings(ids).filter { (id, settings) -> settings.hidesAny(hasCopies = id in copies) }
                val excluded = graph.mangaRepository.getExcludedScanlatorsByMangaIds(settings.keys.toList())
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
            graph.neiroDb.query(
                "SELECT id, source_id, remote_url, remote_title FROM manga WHERE id IN (${it.joinToString()})",
            ) {
                SERIES.copy(id = getLong(0)!!, source = getLong(1)!!, url = getString(2)!!, title = getString(3)!!)
            }
        }.associate { it.id to ChapterListFilter.Settings.of(it) }

    /**
     * Those of the series [mangaIds] with a chapter number that was uploaded more than once: the only ones with copies.
     */
    suspend fun withCopies(mangaIds: Collection<Long>): Set<Long> = mangaIds.chunked(CHUNK).flatMapTo(HashSet()) {
        graph.neiroDb.query(
            """
            SELECT DISTINCT manga_id FROM (
                SELECT manga_id FROM chapter
                WHERE manga_id IN (${it.joinToString()}) AND remote_number IS NOT NULL
                GROUP BY manga_id, remote_number
                HAVING COUNT(*) > 1
            )
            """,
        ) { getLong(0)!! }
    }

    /** The chapters of the series [mangaIds], with only what choosing an upload needs: far cheaper than Mihon's. */
    suspend fun chapters(mangaIds: Collection<Long>): Map<Long, List<Chapter>> = mangaIds.chunked(CHUNK).flatMap {
        val groups = HashMap<String, List<String>>()
        graph.neiroDb.query(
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
        volume = getString(5),
        number = getString(6),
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

    private val EMPTY = Chapter.create()
    private val SERIES = Manga.create()
    private const val CHUNK = 500
}

/** The downloads of the series called [title] in [source]. */
data class SeriesDownloads(val title: String, val source: Long) {
    fun of(chapters: List<Chapter>): Set<Long> =
        ShownUploads.graph.downloadCache.getDownloadedChapterIds(chapters, title, source)

    companion object {
        fun of(manga: Manga) = SeriesDownloads(manga.title, manga.source)
    }
}
