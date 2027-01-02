package neiro.track

import android.content.Context
import eu.kanade.tachiyomi.data.track.model.TrackSearch
import eu.kanade.tachiyomi.util.system.isOnline
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import logcat.LogPriority
import neiro.details.sourceTitle
import neiro.names.SearchByName
import neiro.names.SeriesName
import neiro.network.Connection
import neiro.network.NetworkErrors
import neiro.trackers.siteOf
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaTracker
import kotlin.time.Duration.Companion.seconds

/**
 * The list a series' entry is picked from, by MangaBaka or one tracker at a time. A tap on one is
 * [SeriesTracking.track]. With [isKnownEmpty], as MangaBaka has nothing, a single tracker is searched at once. [only]
 * is the one tracker the entry is for, if it is for one: then a tap is [SeriesTracking.trackOn].
 */
class MatchList internal constructor(
    private val mangaId: Long,
    private val scope: CoroutineScope,
    private val app: SeriesTrackings,
    private val isKnownEmpty: Boolean,
    private val dispatcher: CoroutineDispatcher,
    val only: Long? = null,
) {
    /**
     * What is found for [words] on the tracker [trackerId], or by MangaBaka where that is null. [firstTracker] is the
     * one to offer instead of MangaBaka.
     */
    data class State(val words: String, val trackerId: Long?, val firstTracker: Long, val results: Results)

    sealed interface Results {
        data object Searching : Results
        data class Found(val matches: List<Match>) : Results
        data object NoMatch : Results

        /** [isUnreached]: it couldn't be reached, else something else went wrong. [isOffline]: for want of a connection. */
        data class NoAnswer(val isUnreached: Boolean, val isOffline: Boolean = false) : Results
    }

    private val mutableState = MutableStateFlow<State?>(null)

    /** Null for a moment, or without a tracker. */
    val state: StateFlow<State?> = mutableState.asStateFlow()

    private var searching: Job? = null

    init {
        scope.launch(dispatcher) {
            val manga = app.getManga.await(mangaId) ?: return@launch
            val trackers = app.finder.own().values.map { it.id }
            val first = only ?: trackers.firstOrNull() ?: return@launch
            val isTracker = only != null || !app.finder.asksCatalog || (isKnownEmpty && isAloneOrAsked(manga, trackers))
            mutableState.value = State(manga.title, first.takeIf { isTracker }, first, Results.Searching)
            search()
        }
    }

    /** By a name MangaBaka may still have it, by its ids it doesn't. */
    private fun isAloneOrAsked(manga: Manga, trackers: List<Long>) =
        trackers.size == 1 || app.finder.named(manga).keys.any { it in MangaBakaCatalog.ASKED_BY }

    /** Searches for [words] where it did last. */
    fun search(words: String) {
        if (words.isBlank()) return
        mutableState.update { it?.copy(words = words.trim()) }
        search()
    }

    /** Searches [trackerId], or with null MangaBaka: the user said so, whatever the settings say. */
    fun searchOn(trackerId: Long?) {
        mutableState.update { it?.copy(trackerId = trackerId) }
        search()
    }

    fun retry() = search()

    private fun search() {
        val asked = mutableState.value ?: return
        searching?.cancel()
        mutableState.update { it?.copy(results = Results.Searching) }
        searching = scope.launch(dispatcher) {
            val found = find(asked)
            mutableState.update { it?.copy(results = found) }
        }
    }

    private suspend fun find(asked: State): Results = results(app.context) {
        app.getManga.await(mangaId)?.let { manga ->
            asked.trackerId?.let { on(manga, it, asked.words) } ?: inCatalog(manga, asked.words)
        }
    }

    /** What can be tracked, the comics of that name first. */
    private suspend fun inCatalog(manga: Manga, words: String): List<Match> {
        val own = app.finder.own().keys
        val isByTitle = words == manga.title
        val all = if (isByTitle) app.titles.entries(manga) else app.catalog.search(words)
        if (isByTitle) app.titles.searched(manga, all)
        val found = all
            .filter { entry -> entry.mergedWith == null && entry.ids.keys.any { it in own } }
        // It may be there under its source's title only
        val isBySource = isByTitle && SameSeries.named(words, all).isEmpty()
        return ordered(if (isBySource) manga.sourceTitle else words, found)
    }

    private suspend fun on(manga: Manga, trackerId: Long, words: String): List<Match> {
        val tracker = app.finder.loggedIn(trackerId) ?: return emptyList()
        val found = SearchByName.tracks(manga, words, tracker::search).distinctBy { it.remote_id }
        return SameSeries.ordered(manga, found).map { Match.of(siteOf(trackerId)!!, it) }
    }

    companion object {
        private val PATIENCE = 20.seconds

        /** What [find] gives, null for no answer, and what keeps it from that. */
        internal suspend fun results(
            context: Context,
            connection: Connection = Connection(context),
            find: suspend () -> List<Match>?,
        ): Results = try {
            val found = if (context.isOnline()) withTimeoutOrNull(PATIENCE) { find() } else null
            when {
                found == null -> noAnswer(isUnreached = true, connection)
                found.isEmpty() -> Results.NoMatch
                else -> Results.Found(found)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Mihon's trackers throw errors too, for a status they don't know
            logcat(LogPriority.WARN, e) { "Tracking: no answer to a search" }
            noAnswer(NetworkErrors.isUnreached(e), connection)
        }

        private fun noAnswer(isUnreached: Boolean, connection: Connection) =
            Results.NoAnswer(isUnreached, isOffline = isUnreached && connection.isLost())

        /** The comics the catalog [found] for [words], those of that name first. */
        internal fun ordered(words: String, found: List<CatalogEntry>): List<Match> {
            val named = SameSeries.named(words, found).toSet()
            return found.filterNot { isNovel(it.type) }.sortedBy { it !in named }.map(Match::of)
        }
    }
}

/** The comics [found] for [manga]'s own name: what has one of its names first, then its author's. */
internal fun SameSeries.ordered(manga: Manga, found: List<TrackSearch>): List<TrackSearch> {
    val series = Known(manga)
    return found.filterNot { isNovel(it.publishing_type) }
        .sortedWith(compareBy({ !series.hasName(it) }, { !series.hasAuthor(it) }))
}

private fun isNovel(type: String) = type.contains("novel", ignoreCase = true)

private class Known(manga: Manga) {
    private val names = SeriesName.all(manga).mapTo(HashSet(), SeriesName::key)
    private val people = people(listOfNotNull(manga.author, manga.artist))

    fun hasName(entry: TrackSearch) = SeriesName.key(entry.title) in names

    fun hasAuthor(entry: TrackSearch) = people(entry.authors + entry.artists).any { it in people }
}

/** Who [credits] name, each written the same whatever the order of the names and the spelling of long vowels. */
private fun people(credits: List<String>): Set<String> =
    credits.flatMap { it.split(BETWEEN_PEOPLE) }.mapNotNullTo(HashSet()) { person ->
        person.split(' ', '-', '.').map { SeriesName.key(it).replace(LONG_VOWEL, "$1") }
            .filter { it.isNotBlank() }
            .sorted()
            .joinToString("")
            .ifEmpty { null }
    }

private val BETWEEN_PEOPLE = Regex("""[,;/&、，]""")
private val LONG_VOWEL = Regex("""([ou])[ou]""")

internal fun Match.Companion.of(site: MangaTracker, entry: TrackSearch) = Match(
    title = entry.title,
    type = entry.publishing_type,
    year = YEAR.find(entry.start_date)?.value?.toInt(),
    cover = entry.cover_url,
    ids = mapOf(site to TrackFinder.idOf(site, entry)),
    isFromCatalog = false,
)

private val YEAR = Regex("""\d{4}""")
