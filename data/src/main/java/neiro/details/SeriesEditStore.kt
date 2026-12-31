package neiro.details

import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import logcat.LogPriority
import neiro.data.db.NeiroDb
import tachiyomi.core.common.util.system.logcat
import tachiyomi.data.Database
import tachiyomi.data.manga.MangaMapper
import tachiyomi.domain.history.model.HistoryWithRelations
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaStatus
import tachiyomi.domain.updates.model.UpdatesWithRelations

/**
 * What the user edited of each series, in one row per series beside Mihon's columns, which keep what the source says.
 * Mihon's repositories hand out every library series with its edits on it ([shown], [titled]), so that all of the app
 * shows, searches and sorts by them; what goes back to a source, into the columns or names a folder takes
 * [asGiven] or [sourceTitle]. Edits of a series outside the library wait until it is back.
 */
@Inject
@SingleIn(AppScope::class)
class SeriesEditStore(private val db: NeiroDb, private val database: Database) {

    /** The details of [mangaId] as its source has them and the user's edits, now and whenever either changes. */
    fun observe(mangaId: Long): Flow<EditedSeries> = db.followed("manga")
        .mapNotNull { db.transaction { given(mangaId)?.let { EditedSeries(it, SeriesEdits.of(stored(mangaId))) } } }
        .distinctUntilChanged()

    /**
     * Makes the edits of [mangaId] what [change] makes of them, in one step whatever number of fields that is, and
     * returns what they were: `change(id) { before }` takes it back. A value the source has too isn't kept.
     */
    @IgnorableReturnValue
    suspend fun change(mangaId: Long, change: (SeriesEdits) -> SeriesEdits): SeriesEdits =
        SeriesEdits.of(store(mangaId) { change(SeriesEdits.of(it)).over(it) })

    /** Stores what [change] makes of the row of [mangaId], fields this version can't read included; returns what it was. */
    @IgnorableReturnValue
    private suspend fun store(mangaId: Long, change: (JsonObject) -> JsonObject): JsonObject = db.transaction {
        val before = stored(mangaId)
        val given = given(mangaId) ?: return@transaction before
        val after = change(before).let { SeriesEdits.of(it).against(given).over(it) }
        if (after != before) {
            if (after.isEmpty()) {
                db.execute("DELETE FROM $TABLE WHERE manga_id = ?", mangaId)
            } else {
                db.execute(
                    "INSERT INTO $TABLE(manga_id, edits) VALUES (?, ?) " +
                        "ON CONFLICT(manga_id) DO UPDATE SET edits = excluded.edits",
                    mangaId,
                    after.toString(),
                )
            }
            // Whatever shows the series reads it again, as after a change of its columns
            db.mihonChanged("manga")
        }
        before
    }

    /**
     * Gives [to] the edits of [from], the same series at another source. Those [to] has are of an earlier stay and go,
     * unless it [wasInLibrary]: then they fill in, or stay with [keepsOwn]. The link of a cover goes with that cover: it is
     * the one of [from] if that [takesCover] along.
     */
    suspend fun copy(from: Long, to: Long, wasInLibrary: Boolean, keepsOwn: Boolean, takesCover: Boolean) {
        val edits = stored(from)
        store(to) { stored ->
            val own = if (wasInLibrary) stored else NOTHING
            val all = if (keepsOwn) edits + own else own + edits
            val cover = (if (takesCover) edits else own)[COVER]
            JsonObject(if (cover == null) all - COVER else all + (COVER to cover))
        }
    }

    /**
     * The stored edits of [mangaIds], in the library or not, for a backup; without those that have none, and without a
     * banner that is a file of this phone or has a key or the like in its address.
     */
    suspend fun encoded(mangaIds: List<Long>): Map<Long, String> = db.query(
        "SELECT manga_id, edits, $BANNER FROM $TABLE WHERE manga_id IN (SELECT value FROM json_each(?))",
        Json.encodeToString(mangaIds),
    ) { Triple(getLong(0)!!, getString(1)!!, getString(2)) }.associate { (id, edits, banner) ->
        // An empty one is none, in the place of the source's
        val isKept = banner.isNullOrEmpty() || isLinkToKeep(banner)
        id to if (isKept) edits else JsonObject(read(id, edits) - "banner").toString()
    }

    /** The banners that are files of this phone. */
    suspend fun bannerFiles(): Set<String> =
        db.query("SELECT DISTINCT $BANNER FROM $TABLE WHERE ($BANNER) LIKE 'file:%'") { getString(0)!! }.toSet()

    /** Where the cover of [mangaId] is from, null when that isn't known or it has none of the user's. */
    suspend fun cover(mangaId: Long): Edit<String>? = SeriesEdits.of(stored(mangaId)).cover

    /** Where the covers of the library's series are from, by series. */
    suspend fun covers(): Map<Long, Edit<String>> = db.query(
        "SELECT e.manga_id, $LINK $OF_LIBRARY AND $LINK IS NOT NULL",
    ) { getLong(0)!! to getString(1)!! }.mapNotNull { (id, text) ->
        decoded(id, """{"$COVER":$text}""").cover?.let { link -> id to link }
    }.toMap()

    /**
     * Runs [block] if the cover of [mangaId] is still to be the one from [link]. No migration or restore can change that
     * meanwhile.
     */
    suspend fun ifCover(mangaId: Long, link: Edit<String>, block: suspend () -> Unit) = db.transaction {
        if (cover(mangaId) == link) block()
    }

    /**
     * Adds the [encoded] edits of a backup to the series [url] of [source]; what the user edited here stays, and so does
     * the cover of one that [hasCover].
     */
    suspend fun restore(source: Long, url: String, encoded: String, hasCover: (mangaId: Long) -> Boolean) {
        val id = db.queryOne("SELECT id FROM manga WHERE source_id = ? AND remote_url = ?", source, url) {
            getLong(0)!!
        }
        if (id == null) return
        store(id) { own ->
            val edits = read(id, encoded)
            JsonObject((if (hasCover(id)) edits - COVER else edits) + own)
        }
    }

    /** [manga] with the user's edits. */
    suspend fun shown(manga: Manga): Manga = safely(manga) {
        if (manga.favorite) manga.edited(edits("e.manga_id = ?", manga.id)[manga.id]) else manga
    }

    suspend fun shown(manga: List<Manga>): List<Manga> = shown(manga, { it }, { _, shown -> shown })

    suspend fun shownLibrary(series: List<LibraryManga>): List<LibraryManga> =
        shown(series, { it.manga }, { item, shown -> item.copy(manga = shown) })

    /** Each of [items] with the user's edits on its series, which [manga] gets out of it and [with] puts back. */
    suspend fun <T> shown(items: List<T>, manga: (T) -> Manga, with: (T, Manga) -> T): List<T> = safely(items) {
        // Only the few that have any are touched, off the thread that shows them
        val edits = if (items.isEmpty()) emptyMap() else edits()
        if (edits.isEmpty()) return@safely items
        withContext(Dispatchers.Default) {
            items.map { item -> edits[manga(item).id]?.let { with(item, manga(item).edited(it)) } ?: item }
        }
    }

    /** Each of [items], rows with the title of a series, with the one the user gave it. */
    suspend fun <T> titled(items: List<T>, mangaId: (T) -> Long, with: (T, String) -> T): List<T> = safely(items) {
        val titles = if (items.isEmpty()) emptyMap() else titles()
        if (titles.isEmpty()) return@safely items
        items.map { item -> titles[mangaId(item)]?.let { with(item, it) } ?: item }
    }

    /** The library series the user gave a title with [text] in it, which SQL on Mihon's columns doesn't find. */
    suspend fun named(text: String): List<Long> = safely(emptyList()) {
        if (text.isBlank()) {
            emptyList()
        } else {
            titles().filterValues {
                it.contains(text, ignoreCase = true)
            }.keys.toList()
        }
    }

    /** The titles the user gave, by series of the library. */
    suspend fun titles(): Map<Long, String> = db.query(
        "SELECT e.manga_id, ${value("title", "text")} AS title $OF_LIBRARY AND title IS NOT NULL",
    ) { getLong(0)!! to getString(1)!! }.toMap()

    /** The statuses the user gave, by series of the library. */
    suspend fun statuses(): Map<Long, MangaStatus> = db.query(
        "SELECT e.manga_id, ${value("status", "integer")} AS status $OF_LIBRARY AND status IS NOT NULL",
    ) { getLong(0)!! to MangaStatus.fromCode(getLong(1)!!.toInt()) }.toMap()

    /** The edits of the library's series. */
    suspend fun edits(): Map<Long, SeriesEdits> = edits("1")

    private suspend fun edits(where: String, vararg args: Any?): Map<Long, SeriesEdits> =
        db.query("SELECT e.manga_id, e.edits $OF_LIBRARY AND $where", *args) { getLong(0)!! to getString(1)!! }
            .let { rows ->
                withContext(Dispatchers.Default) { rows.associate { (id, text) -> id to decoded(id, text) } }
            }

    private suspend fun stored(mangaId: Long): JsonObject =
        db.queryOne("SELECT edits FROM $TABLE WHERE manga_id = ?", mangaId) { getString(0)!! }
            ?.let { read(mangaId, it) }
            ?: NOTHING

    private suspend fun given(mangaId: Long): SeriesDetails? =
        database.mangaQueries.getMangaById(mangaId, MangaMapper::mapManga).awaitAsOneOrNull()?.details

    private fun decoded(mangaId: Long, text: String): SeriesEdits =
        readable(mangaId, SeriesEdits.NONE) { SeriesEdits.decoded(text) }

    private fun read(mangaId: Long, text: String): JsonObject = readable(mangaId, NOTHING) { SeriesEdits.fields(text) }

    private fun <T> readable(mangaId: Long, none: T, read: () -> T): T = try {
        read()
    } catch (e: IllegalArgumentException) {
        logcat(LogPriority.ERROR, e) { "Unreadable edits of series $mangaId" }
        none
    }

    /** Edits that can't be read never keep the library from showing. */
    private suspend fun <T> safely(source: T, read: suspend () -> T): T = try {
        read()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        logcat(LogPriority.ERROR, e) { "Couldn't read the edits of series" }
        source
    }

    private companion object {
        const val TABLE = "neiro_series_edit"
        const val BANNER = "CASE WHEN json_valid(edits) THEN json_extract(edits, '$.banner.value') END"
        const val COVER = "cover"
        const val LINK = "CASE WHEN json_valid(e.edits) THEN CASE json_type(e.edits, '$.$COVER') WHEN 'object' THEN " +
            "json_extract(e.edits, '$.$COVER') END END"
        const val OF_LIBRARY =
            "FROM $TABLE e JOIN manga m ON m.id = e.manga_id WHERE m.user_favorite_at IS NOT NULL"

        val NOTHING = JsonObject(emptyMap())

        /** The value of a [field], null for one that isn't of [type] or in a row that isn't JSON, which fails a query. */
        fun value(field: String, type: String) = "CASE WHEN json_valid(e.edits) THEN " +
            "CASE json_type(e.edits, '$.$field.value') WHEN '$type' THEN json_extract(e.edits, '$.$field.value') END END"
    }
}

@JvmName("titledHistory")
internal suspend fun SeriesEditStore.titled(rows: List<HistoryWithRelations>): List<HistoryWithRelations> =
    titled(rows, { it.mangaId }) { row, title -> row.copy(title = title, sourceTitle = row.title) }

@JvmName("titledUpdates")
internal suspend fun SeriesEditStore.titled(rows: List<UpdatesWithRelations>): List<UpdatesWithRelations> =
    titled(rows, { it.mangaId }) { row, title -> row.copy(mangaTitle = title, sourceTitle = row.mangaTitle) }
