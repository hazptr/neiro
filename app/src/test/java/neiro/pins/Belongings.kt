package neiro.pins

import eu.kanade.tachiyomi.data.download.DownloadCache
import eu.kanade.tachiyomi.util.lang.Hash.md5
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mihon.core.common.MangaOrdinal
import neiro.chapters.chapterNumber
import neiro.details.Edit
import neiro.details.sourceTitle
import neiro.library.SeriesKey
import neiro.readinglog.Sitting
import neiro.series.SeriesSettings
import neiro.series.StoredSet.encode
import neiro.track.Pick
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.history.model.HistoryUpdate
import tachiyomi.domain.track.model.Track
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

internal const val OLD_SOURCE = 7L
internal const val NEW_SOURCE = 6L

internal const val OLD = 1L
internal const val NEW = 2L

/** The folders of [OLD] and [NEW], which have one title. */
internal const val OLD_FOLDER = "/Northwind (EN)/Ember Peak"
internal const val NEW_FOLDER = "/Moonrise (EN)/Ember Peak"

/** What a series has besides its chapters, files and place in the library, each with everything the app keeps of it. */
internal val SETTINGS = mapOf(
    SeriesSettings.UPLOADS_MODE to "ALL_UPLOADS",
    SeriesSettings.UPLOADS_GROUP_ORDER to encode(listOf("Lantern")),
    SeriesSettings.UPLOADS_SEEDED to encode(listOf("Harbour")),
    SeriesSettings.UPLOADS_PICKS to "picks",
    SeriesSettings.CHAPTER_THUMBNAILS to "shown",
    SeriesSettings.CHAPTER_LANGUAGE_DISPLAY to "code",
    SeriesSettings.CHAPTER_LANGUAGES_HIDDEN to encode(listOf("fr")),
    SeriesSettings.UNMATCHED_DISMISSED to "3",
    SeriesSettings.HOME_HIDDEN to "true",
    SeriesSettings.CHAPTERS_FROM_PLACE to "true",
    SeriesSettings.PAGE_SHAPE to "0.7",
)
internal val LOCKED = mapOf(SeriesSettings.CHAPTERS_LOCKED to "only")

/** What the user said of the series' tracking, and what is still to be linked. */
internal val TRACKING = mapOf(
    SeriesSettings.TRACKERS_UNLINKED to encode(listOf("1")),
    SeriesSettings.TRACKERS_MATCHED to encode(listOf("2:500")),
    SeriesSettings.TRACKING_ASKED to encode(listOf("volumes")),
    SeriesSettings.TRACKING_SCORE to "8",
    SeriesSettings.TRACKING_WAVED_OFF to "32.0",
    "picked links" to "[1 to 77]",
    "waits for its ids" to "true",
)

/** What is kept by the series' row and is of its source. */
internal val BY_ROW = setOf("related titles", "last update", "migrator version", "no ids there", "Home's page")

internal suspend fun PinnedApp.series(
    id: Long,
    source: Long,
    url: String = "/$id",
    title: String = "Ember Peak",
    isInLibrary: Boolean = true,
) {
    data.manga(id, url, source, isInLibrary)
    data.exec("UPDATE manga SET remote_title = ?, remote_memo = CAST('{}' AS BLOB) WHERE id = ?", title, id)
    if (isRetitled) data.edits.change(id) { it.copy(title = Edit("Retitled $id")) }
}

/** Adds the chapter [id] of the series [mangaId], [change]d. */
@IgnorableReturnValue
internal suspend fun PinnedApp.chapter(
    id: Long,
    mangaId: Long,
    number: Int,
    group: String? = null,
    change: Chapter.() -> Chapter = { this },
): Chapter {
    val new = newChapter(id, mangaId, number, group).change()
    val made = now.chapters.updateFromRemote(emptyList(), listOf(new), emptyList()).single()
    data.exec("UPDATE chapter SET id = ? WHERE id = ?", id, made.id)
    return now.chapter(id)
}

/** A chapter as [chapter] adds it, its row's id aside. */
internal fun newChapter(id: Long, mangaId: Long, number: Int, group: String? = null) = Chapter.create().copy(
    mangaId = mangaId,
    url = "/c$id",
    name = "Chapter $number",
    number = MangaOrdinal.parse("$number"),
    scanlators = listOfNotNull(group),
    sourceOrder = 100L - number,
    dateFetch = Instant.fromEpochMilliseconds(id),
)

/** Two series of one title at two sources, the first in the library with five of everything there is. */
internal suspend fun PinnedApp.twoSources() {
    source(OLD_SOURCE, "Northwind")
    source(NEW_SOURCE, "Moonrise")
    series(OLD, OLD_SOURCE)
    series(NEW, NEW_SOURCE, isInLibrary = false)
}

/** Gives the series [id] everything a series can have, but chapters and downloads; needs a chapter. */
internal suspend fun PinnedApp.fill(id: Long) {
    val chapter = now.chaptersOf(id).first()
    data.category(5)
    data.category(6)
    now.mangas.setMangaCategories(id, listOf(5, 6))
    data.exec(
        "UPDATE manga SET user_favorite_at = 1000, user_notes = 'A note', user_reader_flags = 2, " +
            "user_chapter_flags = 4 WHERE id = ?",
        id,
    )
    now.tracks.upsert(Track(0, id, 2, 500, null, "Ember Peak", 0.0, 1.0, 0, 0, 1, 7.0, "", null, null, false))
    now.cover(id, "cover")
    data.edits.change(id) { it.copy(author = Edit("Somebody")) }
    data.exec("INSERT INTO excluded_scanlator(manga_id, scanlator) VALUES (?, 'Harbour')", id)

    val key = SeriesKey.of(now.manga(id))
    (SETTINGS + LOCKED).forEach { (name, value) -> now.settings.setNow(key, name, value) }
    TRACKING.keys.filter { it.startsWith("track") }.forEach { now.settings.setNow(key, it, TRACKING[it]) }
    now.auto.track(id, listOf(Pick(1, "77")))
    now.auto.trackByIds(now.manga(id), isEverywhere = false)

    now.history.upsertHistory(HistoryUpdate(chapter.id, Instant.fromEpochMilliseconds(50), 60_000))
    now.readingLog.record(chapter.id, Sitting(Instant.fromEpochMilliseconds(id), 0, 5.minutes, 9, true))

    data.exec("INSERT INTO neiro_related_section VALUES (?, '', 1, 0)", id)
    data.exec("INSERT INTO neiro_update_last VALUES (?, 1, NULL, 0, 1)", id)
    now.migrators.advance("ext", listOf(id), 3)
    data.exec("INSERT INTO neiro_source_asked VALUES (?)", id)
    data.exec("INSERT INTO neiro_home_page VALUES (?, ?, 0.5, 3, NULL, NULL, '', '', 0, 1)", id, chapter.id)
}

/** What the series [id] has of what [fill] gives, by name; without what it hasn't. */
internal suspend fun PinnedApp.belongings(id: Long): Map<String, String> {
    val manga = now.manga(id)
    val key = SeriesKey.of(manga)
    suspend fun rows(sql: String) = data.column(sql).joinToString()
    val settings = data.rows(
        "SELECT name, value FROM neiro_series_setting WHERE source_id = ${key.source} AND url = '${key.url}'",
        2,
    ).associate { (name, value) -> name!! to value!! }
    return settings + mapOf(
        "library since" to manga.favoriteAt?.toEpochMilliseconds()?.toString().orEmpty(),
        "categories" to rows("SELECT category_id FROM manga_category WHERE manga_id = $id ORDER BY category_id"),
        "links" to now.tracks.getTracksByMangaId(id).joinToString { "${it.trackerId}:${it.remoteId} ${it.score}" },
        "cover" to now.covers.getCustomCoverFile(id).takeIf { it.exists() }?.readText().orEmpty(),
        "list settings" to "${manga.chapterFlags}".notZero(),
        "reader settings" to "${manga.viewerFlags}".notZero(),
        "notes" to manga.notes,
        "edited details" to
            rows(
                "SELECT json_extract(edits, '$.author.value') FROM neiro_series_edit " +
                    "WHERE manga_id = $id AND json_type(edits, '$.author') IS NOT NULL",
            ),
        "groups left out" to rows("SELECT scanlator FROM excluded_scanlator WHERE manga_id = $id"),
        "history" to rows("SELECT read_at FROM history WHERE manga_id = $id"),
        "reading log" to rows(
            "SELECT t.chapter_url FROM neiro_read_sitting t JOIN neiro_read_series s ON s.id = t.series_id " +
                "WHERE s.source_id = ${key.source} AND s.url = '${key.url}' ORDER BY t.started_at",
        ),
        "picked links" to now.auto.picks(id).first().map { "${it.trackerId} to ${it.id}" }.toString().notEmptyList(),
        "waits for its ids" to "${now.auto.isInLine(id).first()}".replace("false", ""),
        "related titles" to rows("SELECT fetched_at FROM neiro_related_section WHERE manga_id = $id"),
        "last update" to rows("SELECT at FROM neiro_update_last WHERE manga_id = $id"),
        "migrator version" to rows("SELECT version FROM neiro_source_migrator WHERE manga_id = $id"),
        "no ids there" to rows("SELECT 1 FROM neiro_source_asked WHERE manga_id = $id"),
        "Home's page" to rows("SELECT page FROM neiro_home_page WHERE manga_id = $id"),
    ).filterValues { it.isNotEmpty() }
}

private fun String.notZero() = takeIf { it != "0" }.orEmpty()

private fun String.notEmptyList() = takeIf { it != "[]" }.orEmpty()

/** Everything [fill] gives, by name. */
internal val EVERYTHING: Set<String> = SETTINGS.keys + LOCKED.keys + TRACKING.keys + BY_ROW + setOf(
    "library since", "categories", "links", "cover", "list settings", "reader settings", "notes",
    "edited details", "groups left out", "history", "reading log",
)

/** What of [EVERYTHING] each table has. [BelongingsTest] fails for one that is neither here nor in [NOT_KEPT]. */
internal val KEPT_IN: Map<String, Set<String>> = mapOf(
    "neiro_series_setting" to SETTINGS.keys + LOCKED.keys + TRACKING.keys.filter { it.startsWith("track") },
    "neiro_series_edit" to setOf("edited details"),
    "neiro_read_series" to setOf("reading log"),
    "neiro_read_sitting" to setOf("reading log"),
    "neiro_related_section" to setOf("related titles"),
    "neiro_related_title" to setOf("related titles"),
    "neiro_update_last" to setOf("last update"),
    "neiro_source_migrator" to setOf("migrator version"),
    "neiro_source_asked" to setOf("no ids there"),
    "neiro_home_page" to setOf("Home's page"),
)

/** The other tables, and why a series takes nothing along from them. */
internal val NOT_KEPT: Map<String, String> = mapOf(
    "neiro_kept_chapter" to "goes with the files, as Downloads.records",
    "neiro_download" to "goes with the files, as Downloads.index",
    "neiro_open_journal" to "of a move of files, not of a series",
    "neiro_category_parent" to "of a category",
    "neiro_category_lock" to "of a category",
    "neiro_update_run" to "of an update of the library",
    "neiro_update_result" to "of an update of the library, whose last one is kept",
    "neiro_series_work" to "of the row's ids, and asked for again",
    "neiro_title_match" to "of the row's title, and asked for again",
    "neiro_scan_series" to "of the last scan, which begins anew",
    "neiro_scan_tracker" to "of the last scan: to undo a link of the row it was made for",
)

/** What of [had] the series [id] doesn't have, or has another of. */
internal suspend fun PinnedApp.lost(had: Map<String, String>, id: Long): Set<String> {
    had.keys shouldBe EVERYTHING
    val has = belongings(id)
    return had.filter { (name, value) -> has[name] != value }.keys
}

/** The chapters of the series [id] in reading order, as "2 read marked p5". */
internal suspend fun PinnedApp.marks(id: Long): List<String> =
    now.chaptersOf(id).sortedBy { it.chapterNumber }.map { chapter ->
        listOfNotNull(
            chapter.number,
            "read".takeIf { chapter.read },
            "marked".takeIf { chapter.bookmark },
            "p${chapter.lastPageRead}".takeIf { chapter.lastPageRead > 0 },
        ).joinToString(" ")
    }

/** What the app holds of the downloads of the series [id], whose folder is [folder]. */
internal data class Downloads(
    val files: List<String>,
    /** What the download index has, null without a folder. */
    val index: Set<String>?,
    val rows: List<Long>,
    /** The chapters not on the source, by url; hidden ones too. */
    val records: Set<String> = emptySet(),
    val queue: List<Long> = emptyList(),
)

internal suspend fun PinnedApp.downloads(id: Long = OLD, folder: String = OLD_FOLDER): Downloads {
    val manga = now.manga(id)
    return Downloads(
        files = storage.names(folder).sorted(),
        index = now.index.chapterDirNames(manga.sourceTitle, manga.source),
        rows = now.chaptersOf(id).map { it.id }.sorted(),
        records = now.kept.of(SeriesKey.of(manga)).keys,
        queue = now.queued,
    )
}

/** Puts a folder per name of [names] into [folder], as finished downloads. */
internal fun PinnedApp.downloaded(folder: String, vararg names: String) = names.forEach { name ->
    if (name.endsWith(".cbz")) {
        storage.putFile(folder, name, name.toByteArray())
    } else {
        storage.putFolder(folder, name, mapOf("001.jpg" to name.toByteArray()))
    }
}

/** Runs [block] on a phone of its own, and on another where the user gave the series other titles. */
internal fun pinned(scheme: String = "content", block: suspend PinnedApp.() -> Unit) {
    for (isRetitled in listOf(false, true)) {
        withClue("retitled: $isRetitled") {
            PinnedApp(scheme, isRetitled).use { app -> runBlocking { app.block() } }
        }
    }
}

/** What the name of a chapter at [url] ends in with "chapter name hash". */
internal fun hashOf(url: String) = md5(url).take(6)

/** The index built again from the storage. */
internal suspend fun DownloadCache.rebuild() {
    invalidateCache()
    awaitIndex()
}
