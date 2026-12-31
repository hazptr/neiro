package neiro.track

import android.content.Context
import androidx.compose.runtime.Immutable
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.data.track.model.TrackSearch
import eu.kanade.tachiyomi.util.system.isOnline
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import logcat.LogPriority
import mihon.core.metro.AppCoroutineScope
import mihon.domain.source.interactor.UpdateMangaFromRemote
import neiro.data.db.NeiroDb
import neiro.data.db.NeiroTables
import neiro.details.sourceTitle
import neiro.library.SeriesKey
import neiro.names.SeriesName
import neiro.network.Connection
import neiro.series.SeriesSettings
import neiro.series.SeriesSettingsImport
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaTracker
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

/**
 * An entry that may be a series, from MangaBaka or, with [isFromCatalog] false, from one tracker's own search. [type]
 * is the site's word ("manga", "Light novel"), [ids] are its entries on the trackers.
 */
@Immutable
@Serializable
data class Match(
    val title: String,
    val type: String,
    val year: Int?,
    val cover: String,
    val ids: Map<MangaTracker, String>,
    val isFromCatalog: Boolean = true,
) {
    companion object {
        internal fun of(entry: MangaBakaCatalog.Entry) = Match(
            title = entry.title.orEmpty(),
            type = entry.type,
            year = entry.year,
            cover = entry.cover?.x150?.x2.orEmpty(),
            ids = entry.ids,
        )

        internal fun of(site: MangaTracker, entry: TrackSearch) = Match(
            title = entry.title,
            type = entry.publishing_type,
            year = YEAR.find(entry.start_date)?.value?.toInt(),
            cover = entry.cover_url,
            ids = mapOf(site to TrackFinder.idOf(site, entry)),
            isFromCatalog = false,
        )

        private val YEAR = Regex("""\d{4}""")
    }
}

/** Finds the series whose source names no id of use by their name, and has the source name its ids where it can. */
@Inject
@SingleIn(AppScope::class)
class TitleLookup(
    private val context: Context,
    private val getManga: GetManga,
    private val finder: TrackFinder,
    private val catalog: MangaBakaCatalog,
    private val updateFromRemote: UpdateMangaFromRemote,
    private val sourceAsked: SourceAsked,
    private val seriesSettings: SeriesSettings,
    private val db: NeiroDb,
    @AppCoroutineScope private val appScope: CoroutineScope,
) {
    /** The lookups under way, by series id. */
    private val looking = HashMap<Long, Deferred<Answer>>()

    /** The [matches], null without an answer: then with [isLost] for want of a connection. */
    class Answer(val matches: List<Match>?, val isLost: Boolean)

    /** What is asked of sources now, by series id. */
    private val asking = HashMap<Long, Deferred<Unit>>()

    /** The sources that never named an id and were asked for one since the app was opened: most never will. */
    private val tried = ConcurrentHashMap.newKeySet<Long>()

    /** What was found before for the name of [manga], null when that is nothing or too long ago. */
    suspend fun known(manga: Manga): List<Match>? = db.queryOne(
        "SELECT matches FROM $KEPT WHERE manga_id = ? AND name = ? AND at >= ?",
        manga.id,
        nameOf(manga),
        oldest(),
    ) { Json.decodeFromString<List<Match>>(getString(0)!!) }

    /** Asks MangaBaka for the comics under the name of [manga], and keeps them. */
    suspend fun search(manga: Manga): List<Match> = keep(manga, entries(manga))

    /**
     * All MangaBaka finds for the title of [manga]. Where the user gave it one the catalog doesn't have, for the one of
     * its source too.
     */
    suspend fun entries(manga: Manga): List<MangaBakaCatalog.Entry> {
        val found = catalog.search(manga.title)
        val isEnough = manga.sourceTitle == manga.title || SameSeries.named(manga.title, found).isNotEmpty()
        return if (isEnough) found else (found + catalog.search(manga.sourceTitle)).distinctBy { it.id }
    }

    /** What the answer for [manga] is kept under: with another title it is asked for again. */
    private fun nameOf(manga: Manga): String =
        listOf(manga.title, manga.sourceTitle).map(SeriesName::key).distinct().joinToString("\n")

    /**
     * The comics MangaBaka has under the name of [manga]. It goes on when nobody waits for
     * it any more: the page was left, and has it at once the next time.
     */
    fun find(manga: Manga): Deferred<Answer> = synchronized(looking) {
        looking.getOrPut(manga.id) {
            appScope.async {
                val connection = Connection(context)
                val matches = try {
                    known(manga) ?: withTimeoutOrNull(PATIENCE) { search(manga) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logcat(LogPriority.WARN, e) { "MangaBaka: no answer about a name" }
                    null
                } finally {
                    synchronized(looking) { looking -= manga.id }
                }
                Answer(matches, isLost = matches == null && connection.isLost())
            }
        }
    }

    /** What is known of the name of [manga], now and whenever that changes. */
    fun answers(manga: Manga): Flow<List<Match>> = db.followed(KEPT).mapNotNull { known(manga) }.distinctUntilChanged()

    /** The user searched for the name of [manga] himself, and MangaBaka gave [found] as [entries]: its page has that too. */
    suspend fun searched(manga: Manga, found: List<MangaBakaCatalog.Entry>) {
        if (finder.isQuiet(manga)) return
        val _ = keep(manga, found)
    }

    private suspend fun keep(manga: Manga, found: List<MangaBakaCatalog.Entry>): List<Match> {
        val matches = SameSeries.named(manga.title, found)
            .ifEmpty { SameSeries.named(manga.sourceTitle, found) }
            .map(Match::of)
        db.transaction {
            db.execute("DELETE FROM $KEPT WHERE manga_id = ? OR at < ?", manga.id, oldest())
            db.execute(
                "INSERT INTO $KEPT(manga_id, name, matches, at) SELECT id, ?, ?, ? FROM manga WHERE id = ?",
                nameOf(manga),
                Json.encodeToString(matches),
                Clock.System.now().toEpochMilliseconds(),
                manga.id,
            )
            db.changed(NeiroTables.TitleMatch)
        }
        return matches
    }

    private fun oldest(): Long = (Clock.System.now() - TrackFinder.FRESH).toEpochMilliseconds()

    /**
     * Has the source name the ids of the series [mangaId], if it isn't known to have none ([SourceAsked]): one that was
     * added before the app kept them has none, until its details are fetched again. A source that never named any is
     * asked for one series only, until the app is closed. It goes on when the page is left, and one opened again waits
     * for the same answer.
     */
    fun askSource(mangaId: Long): Deferred<Unit> = synchronized(asking) {
        asking.getOrPut(mangaId) {
            appScope.async {
                try {
                    fetch(mangaId)
                } finally {
                    synchronized(asking) { asking -= mangaId }
                }
            }
        }
    }

    private suspend fun fetch(mangaId: Long) {
        if (sourceAsked.isAsked(mangaId)) return
        // The page itself fetches one without details
        val manga = getManga.await(mangaId)?.takeIf { it.initialized } ?: return
        if (manga.trackers.isNotEmpty() || finder.isTracked(manga)) return
        if (finder.open(manga).isEmpty() || !context.isOnline()) return
        if (!sourceAsked.isKnown(manga.source) && !tried.add(manga.source)) return
        try {
            val _ = updateFromRemote(manga)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Extensions throw errors too
            logcat(LogPriority.WARN, e) { "Tracking: no answer from the source" }
        }
    }

    /** What the user was asked or said about [manga] before. */
    fun asked(manga: Manga): Set<String> = seriesSettings.get(SeriesKey.of(manga), SeriesSettings.TRACKING_ASKED)
        ?.let(SeriesSettingsImport::decodeSet)
        .orEmpty()

    /** Whether the user said of what was found for [manga] that it is none of it. */
    fun isGivenUp(manga: Manga): Boolean = NO_MATCH in asked(manga)

    companion object {
        /** Among what was [asked]: none of these. */
        const val NO_MATCH = "none"

        /** It answers in half a second, and may want ten to itself first. */
        private val PATIENCE = 20.seconds
        private val KEPT = NeiroTables.TitleMatch.name
    }
}
