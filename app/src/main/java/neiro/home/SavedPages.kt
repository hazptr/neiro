package neiro.home

import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.core.security.SecurityPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import logcat.LogPriority
import neiro.data.db.NeiroDb
import neiro.data.db.NeiroTables
import neiro.library.HiddenSeries
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.model.Chapter
import java.io.File
import java.io.IOException
import java.io.OutputStream
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock

/** The part of a saved picture that is page, not empty reader around it, as shares of its width and height. */
data class PageCrop(val left: Double, val top: Double, val right: Double, val bottom: Double) {

    fun encode(): String = listOf(left, top, right, bottom).joinToString(",")

    companion object {
        val FULL = PageCrop(0.0, 0.0, 1.0, 1.0)

        fun decode(value: String): PageCrop {
            val sides = value.split(',').mapNotNull(String::toDoubleOrNull).map { it.coerceIn(0.0, 1.0) }
            if (sides.size != 4 || sides[0] >= sides[2] || sides[1] >= sides[3]) return FULL
            return PageCrop(sides[0], sides[1], sides[2], sides[3])
        }
    }
}

/** The page a series was left on: where the reader was and [file], the picture of what it showed; null for a strip. */
data class SavedPage(
    val mangaId: Long,
    val chapterId: Long,
    /** How much of the chapter was read, 0 to 1. */
    val share: Double,
    /** Mihon's last page read, by index. */
    val page: Int,
    /** In a long strip, the topmost page on screen and how much of its height was above the screen. */
    val top: StripTop?,
    val crop: PageCrop,
    val file: File?,
    val savedAt: Long,
) {
    /** Whether it still shows where [chapter] was left: the app may have died further on, before a picture was taken. */
    fun isOf(chapter: Chapter): Boolean = chapterId == chapter.id && page == chapter.lastPageRead

    data class StripTop(val page: Int, val offset: Double)
}

/**
 * The page each series was left on, for Home: a picture per series in [dir] and its row in [NeiroTables.HomePage],
 * which is all a long strip has.
 * They are in the cache, since they only repeat what the reader showed: the system and "clear cache" may take them, no
 * backup holds them, and Home shows the cover instead. A series has one picture, all of them stay under [maxPages] and
 * [maxBytes] with the oldest going first, and a picture goes with its series and its series' history. The newest
 * [largePages] are as the reader showed them, those before them are made smaller by [shrink].
 */
@SingleIn(AppScope::class)
class SavedPages internal constructor(
    private val db: NeiroDb,
    private val dir: File,
    private val maxPages: Int = MAX_PAGES,
    private val maxBytes: Long = MAX_BYTES,
    private val largePages: Int = LARGE_PAGES,
    private val shrink: (from: File, to: File) -> Unit = PageImages::shrink,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {

    @Inject
    constructor(db: NeiroDb, context: Context) : this(db, File(context.cacheDir, "neiro_home_pages"))

    private val writes = Mutex()
    private var generation: Long? = null

    /** The series last left in a long strip. */
    @Volatile
    var strips: Set<Long> = emptySet()
        private set

    /** Emits after the pictures changed. */
    val changes: Flow<Unit> = db.changes(NeiroTables.HomePage)

    /** A new name for a picture of the series [mangaId], so no picture is ever shown for another's row. */
    fun newFile(mangaId: Long): File = File(dir, "$mangaId-${now()}.webp")

    /** The pages of the series [mangaIds], by series. */
    suspend fun of(mangaIds: Collection<Long>): Map<Long, SavedPage> {
        if (mangaIds.isEmpty()) return emptyMap()
        return db.query(
            """
            SELECT manga_id, chapter_id, share, page, top_page, top_offset, crop, file, saved_at FROM neiro_home_page
            WHERE manga_id IN (SELECT value FROM json_each(?))
            """,
            Json.encodeToString(mangaIds.toList()),
        ) {
            SavedPage(
                mangaId = getLong(0)!!,
                chapterId = getLong(1)!!,
                share = getDouble(2)!!,
                page = getLong(3)!!.toInt(),
                top = getLong(4)?.let { SavedPage.StripTop(it.toInt(), getDouble(5) ?: 0.0) },
                crop = PageCrop.decode(getString(6)!!),
                file = getString(7)!!.ifEmpty { null }?.let { File(dir, it) },
                savedAt = getLong(8)!!,
            )
        }.associateBy { it.mangaId }
    }

    /**
     * Keeps [page] in place of its series' last one, then writes its picture, if it has one, with [write]. The row comes
     * first and [onKept] tells of it, so Home has the page at once; a picture that can't be written takes its row with
     * it.
     */
    suspend fun save(page: SavedPage, onKept: () -> Unit = {}, write: (OutputStream) -> Unit) = writes.withLock {
        val file = page.file
        val saved = db.execute(
            """
            INSERT OR REPLACE INTO neiro_home_page
                (manga_id, chapter_id, share, page, top_page, top_offset, crop, file, bytes, saved_at)
            SELECT ?, ?, ?, ?, ?, ?, ?, ?, 0, ? WHERE EXISTS (SELECT 1 FROM manga WHERE id = ?)
            """,
            page.mangaId,
            page.chapterId,
            page.share,
            page.page,
            page.top?.page,
            page.top?.offset,
            page.crop.encode(),
            file?.name.orEmpty(),
            page.savedAt,
            page.mangaId,
        )
        if (saved == 0L) return@withLock
        strips = if (file == null) strips + page.mangaId else strips - page.mangaId
        db.changed(NeiroTables.HomePage)
        onKept()
        if (file != null) write(file, write)
        clean()
    }

    private suspend fun write(file: File, write: (OutputStream) -> Unit) {
        val bytes = try {
            dir.mkdirs()
            val part = File(dir, file.name + ".part")
            part.outputStream().use(write)
            check(part.renameTo(file)) { "Can't rename ${part.name}" }
            file.length()
        } catch (e: Exception) {
            db.execute("DELETE FROM neiro_home_page WHERE file = ?", file.name)
            db.changed(NeiroTables.HomePage)
            if (e is CancellationException) throw e
            logcat(LogPriority.WARN, e) { "Home: the page of a series wasn't saved" }
            0L
        }
        if (bytes > 0) db.execute("UPDATE neiro_home_page SET bytes = ? WHERE file = ?", bytes, file.name)
    }

    /** Drops the pictures of the series [mangaIds]. */
    suspend fun drop(mangaIds: Collection<Long>) {
        if (mangaIds.isEmpty()) return
        writes.withLock {
            val dropped = db.execute(
                "DELETE FROM neiro_home_page WHERE manga_id IN (SELECT value FROM json_each(?))",
                Json.encodeToString(mangaIds.toList()),
            )
            if (dropped == 0L) return@withLock
            db.changed(NeiroTables.HomePage)
            clean()
        }
    }

    /** Drops every picture. */
    suspend fun dropAll() = writes.withLock {
        val dropped = db.execute("DELETE FROM neiro_home_page")
        if (dropped > 0L) db.changed(NeiroTables.HomePage)
        clean()
    }

    /**
     * Drops the pictures of series no longer in History (removed there, or cleared), of the oldest series over the
     * limits, those older versions kept of strips, and every file without a row: those of deleted series.
     */
    suspend fun sweep() = writes.withLock {
        val dropped = db.execute(
            """
            DELETE FROM neiro_home_page WHERE saved_at < ? AND NOT EXISTS (
                SELECT 1 FROM history WHERE history.manga_id = neiro_home_page.manga_id AND history.read_at > 0
            )
            """,
            // A series read for the first time: its history may be written after its picture
            now() - HISTORY_GRACE,
        ) + db.execute("UPDATE neiro_home_page SET file = '', bytes = 0 WHERE file != '' AND top_page IS NOT NULL")
        if (dropped > 0L) db.changed(NeiroTables.HomePage)
        clean()
    }

    /** Applies the limits, then leaves only the files that have a row. */
    private suspend fun clean() {
        strips = db.query("SELECT manga_id FROM neiro_home_page WHERE file = ''") { getLong(0)!! }.toSet()
        val rows = db.query(
            "SELECT file, bytes FROM neiro_home_page WHERE file != '' ORDER BY saved_at DESC, manga_id",
        ) {
            getString(0)!! to getLong(1)!!
        }
        var bytes = 0L
        val (kept, over) = rows.withIndex().partition { (index, row) ->
            bytes += row.second
            // The newest stays whatever its size
            index == 0 || (index < maxPages && bytes <= maxBytes)
        }
        over.forEach { db.execute("DELETE FROM neiro_home_page WHERE file = ?", it.value.first) }
        val names = kept.map { (index, row) -> if (index < largePages) row.first else small(row.first) }.toSet()
        if (over.isNotEmpty() || kept.any { it.value.first !in names }) db.changed(NeiroTables.HomePage)
        dir.listFiles().orEmpty().filter { it.name !in names }.forEach(File::delete)
        generation = db.generation(NeiroTables.HomePage)
    }

    /** The name of the picture in [file] made smaller, its own if it already is or can't be. */
    private suspend fun small(file: String): String {
        val from = File(dir, file)
        // The system may have taken it
        if (file.endsWith(SMALL) || !from.exists()) return file
        val name = file.removeSuffix(".webp") + SMALL
        val to = File(dir, name)
        try {
            shrink(from, to)
        } catch (e: IOException) {
            logcat(LogPriority.WARN, e) { "Home: a saved page wasn't made smaller" }
            return file
        }
        db.execute("UPDATE neiro_home_page SET file = ?, bytes = ? WHERE file = ?", name, to.length(), file)
        return name
    }

    /**
     * Keeps the pictures to what may be kept, as long as [scope] runs: none of [locked] series, none at all while
     * [secure] is on, and none of deleted series or series taken out of History.
     */
    fun watch(scope: CoroutineScope, locked: Flow<Set<Long>>, secure: Flow<Boolean>) {
        scope.launch {
            combine(locked, secure) { ids, on -> ids to on }.distinctUntilChanged().collect { (ids, on) ->
                guarded { if (on) dropAll() else drop(ids) }
            }
        }
        scope.launch {
            val changed = Channel<Unit>(Channel.CONFLATED)
            val deleted = Channel<Unit>(Channel.CONFLATED)
            val handles = listOf(
                db.onMihonChange("history") { changed.trySend(Unit) },
                // Written all the time; only a deleted series moves the generation
                db.onMihonChange("manga") { deleted.trySend(Unit) },
            )
            try {
                launch {
                    for (event in deleted) guarded { if (db.generation(NeiroTables.HomePage) != generation) sweep() }
                }
                guarded { sweep() }
                for (event in changed) guarded { sweep() }
            } finally {
                handles.forEach(AutoCloseable::close)
            }
        }
    }

    private suspend fun guarded(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Home: cleaning the saved pages failed" }
        }
    }

    companion object {
        /**
         * Whether a page of the series [mangaId] may be kept: not while reading in [incognito] (null: not known yet),
         * nor with the screen kept secure, nor of a series in a locked view, unlocked or not.
         */
        fun mayKeep(mangaId: Long, incognito: Boolean?, secureScreen: SecurityPreferences.SecureScreenMode): Boolean =
            incognito == false &&
                secureScreen != SecurityPreferences.SecureScreenMode.ALWAYS &&
                !HiddenSeries.isLocked(mangaId)

        /** Home shows about four; the others are for the library's trays. */
        const val MAX_PAGES = 300
        const val MAX_BYTES = 64L * 1024 * 1024

        /** Home's own row is of these. */
        private const val LARGE_PAGES = 12
        private const val SMALL = "-s.webp"
        private const val HISTORY_GRACE = 60_000L
    }
}
