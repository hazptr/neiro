package neiro.preview

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CancellationException
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ChapterRemoteUpdate
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaRemoteUpdate
import tachiyomi.domain.manga.repository.MangaRepository

/**
 * Moves what Neiro kept in its own tables (`neiro_manga_meta`, `neiro_chapter_meta`) into Mihon's columns where those
 * are still empty, then drops the tables. Runs at startup until the tables are gone, so an interrupted move resumes.
 */
@Inject
class PreviewStoreMove(
    private val driver: SqlDriver,
    private val mangaRepository: MangaRepository,
    private val chapterRepository: ChapterRepository,
) {

    suspend fun run() {
        if (!hasTable(MANGA_TABLE) && !hasTable(CHAPTER_TABLE)) return
        val mangaMetas = if (hasTable(MANGA_TABLE)) readMangaMetas() else emptyMap()
        val chapterMetas = if (hasTable(CHAPTER_TABLE)) readChapterMetas() else emptyMap()
        var moved = 0
        (mangaMetas.keys + chapterMetas.keys).forEach { mangaId ->
            try {
                move(mangaId, mangaMetas[mangaId], chapterMetas[mangaId].orEmpty())
                moved++
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                // A series removed since, or a row that no longer reads: Mihon's fields stay as they are
                logcat(LogPriority.WARN, e) { "Couldn't move the stored details of series $mangaId" }
            }
        }
        listOf(MANGA_TABLE, CHAPTER_TABLE, "neiro_manga_preview", "neiro_chapter_preview").forEach {
            driver.execute(null, "DROP TABLE IF EXISTS $it", 0).await()
        }
        logcat { "Moved the stored details of $moved series into Mihon's columns" }
    }

    private suspend fun move(mangaId: Long, mangaMeta: LegacyMangaMeta?, chapterMetas: Map<Long, LegacyChapterMeta>) {
        val manga = mangaRepository.getMangaById(mangaId)
        val filled = mangaMeta?.let { fillFromLegacy(manga, it, fallbackLanguage(manga.source)) } ?: manga
        if (filled != manga) mangaRepository.updateRemote(filled.toRemoteUpdate())
        val updates = chapterRepository.getChapterByMangaId(mangaId).mapNotNull { chapter ->
            fillFromLegacy(chapter, chapterMetas[chapter.id], manga.language, filled.language)
                .takeIf { it != chapter }
                ?.toRemoteUpdate()
        }
        if (updates.isNotEmpty()) chapterRepository.updateFromRemote(emptyList(), emptyList(), updates)
    }

    /** The language Mihon's migration gave the series of [sourceId]: its source's, as that migration maps it. */
    private suspend fun fallbackLanguage(sourceId: Long): String = driver.executeQuery(
        null,
        """
        SELECT CASE language WHEN 'all' THEN 'mul' WHEN '' THEN 'und' WHEN 'other' THEN 'und' ELSE lower(language) END
        FROM source WHERE id = ?
        """.trimIndent(),
        { cursor -> QueryResult.Value(if (cursor.next().value) cursor.getString(0) else null) },
        1,
    ) { bindLong(0, sourceId) }.await() ?: "und"

    private suspend fun hasTable(name: String): Boolean = driver.executeQuery(
        null,
        "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = ?",
        { cursor -> QueryResult.Value(cursor.next().value) },
        1,
    ) { bindString(0, name) }.await()

    private suspend fun readMangaMetas(): Map<Long, LegacyMangaMeta> {
        val rows = mutableMapOf<Long, LegacyMangaMeta>()
        driver.executeQuery(
            null,
            "SELECT manga_id, meta FROM $MANGA_TABLE WHERE meta IS NOT NULL",
            { cursor ->
                while (cursor.next().value) {
                    val meta = decode(cursor.getString(1)!!, LegacyMangaMeta.serializer()) ?: continue
                    rows[cursor.getLong(0)!!] = meta
                }
                QueryResult.Unit
            },
            0,
        ).await()
        return rows
    }

    /** Chapter facts by series id, then by chapter id. */
    private suspend fun readChapterMetas(): Map<Long, Map<Long, LegacyChapterMeta>> {
        val rows = mutableMapOf<Long, MutableMap<Long, LegacyChapterMeta>>()
        driver.executeQuery(
            null,
            "SELECT manga_id, chapter_id, meta FROM $CHAPTER_TABLE",
            { cursor ->
                while (cursor.next().value) {
                    val meta = decode(cursor.getString(2)!!, LegacyChapterMeta.serializer()) ?: continue
                    rows.getOrPut(cursor.getLong(0)!!) { mutableMapOf() }[cursor.getLong(1)!!] = meta
                }
                QueryResult.Unit
            },
            0,
        ).await()
        return rows
    }

    private fun <T> decode(raw: String, serializer: kotlinx.serialization.KSerializer<T>): T? = try {
        legacyJson.decodeFromString(serializer, raw)
    } catch (e: Exception) {
        logcat(LogPriority.WARN, e) { "Unreadable stored details" }
        null
    }

    private companion object {
        const val MANGA_TABLE = "neiro_manga_meta"
        const val CHAPTER_TABLE = "neiro_chapter_meta"
    }
}

/** Every remote field as it is: the title, cover and cover date are left out, so the update keeps them. */
private fun Manga.toRemoteUpdate() = MangaRemoteUpdate(
    id = id,
    title = null,
    author = author,
    artist = artist,
    description = description,
    genre = genre,
    status = status,
    thumbnailUrl = null,
    altTitles = altTitles,
    banner = banner,
    language = language,
    originalLanguage = originalLanguage,
    contentRating = contentRating,
    rating = rating,
    preferredReadingMode = preferredReadingMode,
    externalLinks = externalLinks,
    extraInfo = extraInfo,
    trackers = trackers,
    stats = stats,
    updateStrategy = updateStrategy,
    memo = memo,
    initialized = initialized,
    coverLastModified = null,
)

private fun Chapter.toRemoteUpdate() = ChapterRemoteUpdate(
    id = id,
    name = name,
    volume = volume,
    number = number,
    scanlators = scanlators,
    language = language,
    contentAccess = contentAccess,
    note = note,
    thumbnail = thumbnail,
    stats = stats,
    hasMusic = hasMusic,
    dateUpload = dateUpload,
    sourceOrder = sourceOrder,
    memo = memo,
)

@ContributesTo(AppScope::class)
interface PreviewGraph {
    val previewStoreMove: PreviewStoreMove
}
