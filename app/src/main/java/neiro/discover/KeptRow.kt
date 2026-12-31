package neiro.discover

import android.content.Context
import dev.zacsweers.metro.Inject
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.extension.util.ExtensionLoader
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import logcat.LogPriority
import neiro.data.db.NeiroDb
import neiro.details.SeriesEditStore
import neiro.home.AdultSources
import neiro.home.HomePreferences
import neiro.library.HiddenSeries
import neiro.library.SeriesKey
import neiro.names.SeriesName
import neiro.related.RelatedTitlesStore
import neiro.series.SeriesSettings
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.util.system.logcat
import tachiyomi.data.Database
import tachiyomi.data.manga.MangaMapper
import tachiyomi.domain.manga.model.Manga
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock

/**
 * The [TryNext] row as it was last worked out, for Home's first frame after a start: working it out waits for the
 * extensions. Holds which series and why; what shows of them is read from the database, and only of those that may
 * still be in the row. It is none on another day, and once the library has other series.
 */
class KeptRow internal constructor(
    private val db: NeiroDb,
    database: Database,
    private val edits: SeriesEditStore,
    preferenceStore: PreferenceStore,
    private val notInterested: NotInterested,
    private val gates: Flow<Gates>,
    /** The extension a source is from; null for one of the app's own. */
    private val extensionOf: suspend (sourceId: Long) -> String?,
    /** Whether a source of the extension, null for the app's own, may still be asked. */
    private val isUsable: (sourceId: Long, extension: String?) -> Boolean,
    /** Whether the user took a series off Home. */
    private val isHidden: (Manga) -> Boolean,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {

    @Inject
    constructor(
        context: Context,
        db: NeiroDb,
        database: Database,
        edits: SeriesEditStore,
        preferenceStore: PreferenceStore,
        notInterested: NotInterested,
        adultSources: AdultSources,
        homePreferences: HomePreferences,
        sourcePreferences: SourcePreferences,
        extensionManager: ExtensionManager,
        seriesSettings: SeriesSettings,
    ) : this(
        db = db,
        database = database,
        edits = edits,
        preferenceStore = preferenceStore,
        notInterested = notInterested,
        gates = combine(
            HiddenSeries.hidden,
            HiddenSeries.locked,
            adultSources.ids,
            homePreferences.homeAdult.changes(),
        ) { hidden, locked, adult, showAdult -> Gates(hidden, DiscoverGates(locked, adult, showAdult)) },
        extensionOf = extensionManager::getExtensionPackage,
        isUsable = { id, extension ->
            "$id" !in sourcePreferences.disabledSources.get() && (
                extension == null || (
                    extension !in sourcePreferences.incognitoExtensions.get() &&
                        ExtensionLoader.getExtensionPackageInfoFromPkgName(context, extension) != null
                    )
                )
        },
        isHidden = { seriesSettings.get(SeriesKey.of(it), SeriesSettings.HOME_HIDDEN) != null },
    )

    /** What may show: the user's own series without the [hidden] ones, suggestions by [discover]. */
    internal data class Gates(val hidden: Set<Long>, val discover: DiscoverGates)

    @Serializable
    private data class Row(
        val day: Long,
        /** When it was worked out. */
        val at: Long,
        val library: Library,
        val series: List<Series>,
        /** The extension of each source of a suggestion that has one. */
        val extensions: Map<Long, String>,
    )

    /** Another once series joined the library or left it, also by a restore. */
    @Serializable
    private data class Library(val count: Long, val last: Long?)

    @Serializable
    private data class Entry(val id: Long, val source: Long, val url: String)

    /** A suggestion for its [reasons], else one of the user's own, with [chapters] not started, or stopped at [number]. */
    @Serializable
    private data class Series(
        val entries: List<Entry>,
        val reasons: List<Entry> = emptyList(),
        val chapters: Int? = null,
        val number: Double? = null,
    )

    private data class Stored(val manga: Manga, val hasRead: Boolean, val lastRead: Long)

    private val kept = preferenceStore.getString(Preference.appStateKey("neiro_try_next_row"), "")
    private val mangaMapper = database.mangaQueries.getMangaById(0, MangaMapper::mapManga).mapper

    /** The row kept on [day], of what may show now; null when there is none. */
    suspend fun read(day: Long): List<TryNextSeries>? = orNull {
        val row = keptRow()
        if (row == null || row.day != day || row.library != library()) return@orNull null
        val gates = gates.first()
        val stored = stored(row.series.flatMap { it.entries + it.reasons })
        val usable = HashMap<Long, Boolean>()
        val out = notInterested.keys()

        fun Entry.stored() = stored[id]?.takeIf { it.manga.source == source && it.manga.url == url }
        fun Manga.isUsable() = usable.getOrPut(source) { isUsable(source, row.extensions[source]) }

        fun suggestion(series: Series): Suggestion? {
            val entries = series.entries.mapNotNull { it.stored() }
            val isOut = entries.any {
                it.hasRead || it.manga.favorite || !gates.discover.allow(it.manga) ||
                    SeriesName.keys(it.manga).any(out::contains)
            }
            if (isOut) return null
            val reasons = series.reasons.mapNotNull { it.stored()?.manga }
                .filter { gates.discover.allow(it) && it.isUsable() && !isHidden(it) }
            return Suggestion(entries.map { it.manga }.filter { it.isUsable() }, reasons)
                .takeIf { it.entries.isNotEmpty() && it.reasons.isNotEmpty() }
        }

        fun own(series: Series): Manga? {
            val own = series.entries.single().stored()?.takeIf { it.lastRead <= row.at } ?: return null
            if (series.chapters != null && own.hasRead) return null
            return own.manga.takeIf {
                it.favorite && it.id !in gates.hidden && !isHidden(it) && gates.discover.allowAge(it)
            }
        }

        row.series.mapNotNull { series ->
            if (series.reasons.isNotEmpty()) {
                suggestion(series)?.let { TryNext.of(it.best, TryNextSeries.Reason.Like(it)) }
            } else {
                val reason = series.chapters?.let { TryNextSeries.Reason.NotStarted(it) }
                    ?: TryNextSeries.Reason.Stopped(series.number)
                own(series)?.let { TryNext.of(it, reason) }
            }
        }.ifEmpty { null }
    }

    /** Keeps [row], worked out on [day]. */
    suspend fun keep(day: Long, row: List<TryNextSeries>) {
        val _ = orNull {
            val series = row.map { shown ->
                when (val reason = shown.reason) {
                    is TryNextSeries.Reason.Like ->
                        Series(reason.suggestion.entries.map(::entry), reason.suggestion.reasons.map(::entry))

                    is TryNextSeries.Reason.NotStarted -> Series(listOf(entry(shown)), chapters = reason.chapters)

                    is TryNextSeries.Reason.Stopped -> Series(listOf(entry(shown)), number = reason.number)
                }
            }
            val sources = series.filter { it.reasons.isNotEmpty() }
                .flatMapTo(HashSet()) { one -> (one.entries + one.reasons).map { it.source } }
            val extensions = sources.mapNotNull { id -> extensionOf(id)?.let { id to it } }.toMap()
            val new = Row(day, now(), library(), series, extensions)
            // Home follows a library update, the row mostly stays
            if (keptRow()?.copy(at = new.at) != new) kept.set(Json.encodeToString(new))
        }
    }

    private fun keptRow(): Row? = kept.get().ifEmpty { null }?.let { Json.decodeFromString<Row>(it) }

    private fun entry(manga: Manga) = Entry(manga.id, manga.source, manga.url)

    private fun entry(series: TryNextSeries) = Entry(series.mangaId, series.key.source, series.key.url)

    private suspend fun library(): Library =
        db.queryOne("SELECT COUNT(user_favorite_at), MAX(user_favorite_at) FROM manga") {
            Library(getLong(0)!!, getLong(1))
        }!!

    private suspend fun stored(entries: List<Entry>): Map<Long, Stored> = db.query(
        """
        SELECT ${RelatedTitlesStore.MANGA_SELECT},
            EXISTS (SELECT 1 FROM chapter c WHERE c.manga_id = m.id AND c.user_read = 1),
            (SELECT MAX(h.read_at) FROM history h WHERE h.manga_id = m.id)
        FROM manga m WHERE m.id IN (SELECT value FROM json_each(?))
        """,
        Json.encodeToString(entries.map { it.id }.distinct()),
    ) { Stored(mangaMapper(this), getLong(COLUMNS) == 1L, getLong(COLUMNS + 1) ?: 0) }
        .let { rows -> edits.shown(rows, { it.manga }) { row, manga -> row.copy(manga = manga) } }
        .associateBy { it.manga.id }

    /** The row is worked out anew anyway. */
    private inline fun <T> orNull(block: () -> T?): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        logcat(LogPriority.ERROR, e) { "Try next: the kept row failed" }
        null
    }

    private companion object {
        val COLUMNS = RelatedTitlesStore.MANGA_SELECT.count { it == ',' } + 1
    }
}
