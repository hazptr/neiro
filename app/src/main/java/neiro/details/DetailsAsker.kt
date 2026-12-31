package neiro.details

import android.content.Context
import dev.zacsweers.metro.Inject
import eu.kanade.tachiyomi.data.track.TrackerManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import logcat.LogPriority
import neiro.network.Connection
import neiro.track.MangaBakaCatalog
import neiro.track.MatchList
import neiro.track.TrackFinder
import neiro.trackers.Details
import neiro.trackers.Fact
import neiro.trackers.Place
import neiro.trackers.TrackerDetails
import neiro.trackers.TrackerDetails.Answer
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.ExtraInfo
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaRating
import tachiyomi.domain.manga.model.MangaStatus
import tachiyomi.domain.track.interactor.GetTracks
import tachiyomi.i18n.MR
import kotlin.time.Duration.Companion.seconds

/** Asks trackers what they say of a series, and gives it as a source would. It tracks nothing. */
@Inject
class DetailsAsker(
    private val context: Context,
    private val trackers: TrackerManager,
    private val details: TrackerDetails,
    private val finder: TrackFinder,
    private val catalog: MangaBakaCatalog,
    private val getManga: GetManga,
    private val getTracks: GetTracks,
) {
    internal val mangaBaka: Long get() = trackers.mangaBaka.id

    /**
     * The trackers to ask about [manga], without asking anything: those it is on, then MangaBaka where an id leads to
     * it, and last those that write in another language than the app.
     */
    internal suspend fun whom(manga: Manga): List<Long> {
        val language = context.resources.configuration.locales[0]?.language
        val on = getTracks.await(manga.id).mapTo(HashSet()) { it.trackerId }
        if (finder.allIds(manga).keys.any { it in MangaBakaCatalog.ASKED_BY }) on += mangaBaka
        val foreign = mapOf(trackers.shikimori.id to "ru", trackers.hikka.id to "uk", trackers.bangumi.id to "zh")
            .filterValues { it != language }
        return trackers.trackers.map { it.id }.filter { it in on && details.canAnswer(it) }
            .sortedWith(compareBy({ it in foreign }, { it == mangaBaka }))
    }

    /** What the tracker [who] says of the series [mangaId], by the id of its [entry] there if it was picked. */
    internal suspend fun ask(mangaId: Long, who: Long, entry: Long? = null): Reply? = withContext(Dispatchers.Default) {
        val connection = Connection(context)
        try {
            withTimeout(PATIENCE) { replyOf(mangaId, who, entry) { connection.isLost() } }
        } catch (e: TimeoutCancellationException) {
            logcat(LogPriority.WARN, e) { "No details from a tracker in time" }
            Reply.Failed(connection.isLost())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Whatever is wrong with one site, the others go on
            logcat(LogPriority.ERROR, e) { "No details from a tracker" }
            Reply.Failed(isOffline = false)
        }
    }

    private suspend fun replyOf(mangaId: Long, who: Long, entry: Long?, isLost: () -> Boolean): Reply? {
        val manga = getManga.await(mangaId) ?: return Reply.NotFound
        val link = getTracks.await(mangaId).find { it.trackerId == who }
        val answer = if (link != null && entry == null) {
            details.of(link)
        } else {
            details.of(who) {
                (entry ?: finder.onCatalog(manga, finder.allIds(manga)))?.let { Place(it, "", manga.source) }
            }
        }
        return when (answer) {
            null -> null
            is Answer.Found -> told(who, answer.details, manga.source)
            Answer.None -> Reply.NotFound
            is Answer.No -> Reply.Failed(isOffline = false)
            is Answer.Failed -> Reply.Failed(isOffline = answer.isUnreached && isLost())
        }
    }

    private fun told(who: Long, its: Details, sourceId: Long): Reply.Told {
        val isOwnServer = who == trackers.komga.id || who == trackers.suwayomi.id
        val cover = its.cover?.let { address ->
            if (isOwnServer) {
                PictureFrom.Source(address, sourceId)
            } else {
                address.toHttpUrlOrNull()?.let(PictureFrom::Web)
            }
        }
        val year = its.year?.let { ExtraInfo(context.stringResource(MR.strings.neiro_edit_year), "$it") }
        return Reply.Told(
            who,
            SeriesDetails(
                title = its.title.orEmpty(),
                author = its.authors.joinToString(),
                artist = its.artists.joinToString(),
                description = its.description,
                status = its.status ?: MangaStatus.Unknown,
                genre = its.tags,
                banner = its.banner,
                altTitles = its.names.map { it.text },
                externalLinks = its.links,
                extraInfo = listOfNotNull(year) + its.facts.map(::lineOf),
                originalLanguage = its.originalLanguage,
                contentRating = its.contentRating,
                rating = its.rating?.let { MangaRating(it, votes = null) },
            ),
            cover,
        )
    }

    private fun lineOf(fact: Fact): ExtraInfo {
        val name = when (fact.kind) {
            Fact.Kind.PUBLISHER, Fact.Kind.LICENSEE -> MR.strings.neiro_edit_publisher
            Fact.Kind.MAGAZINE -> MR.strings.neiro_edit_magazine
        }
        return ExtraInfo(context.stringResource(name), fact.value)
    }

    /** The entries MangaBaka finds for [words]. */
    internal suspend fun search(words: String): MatchList.Results = withContext(Dispatchers.Default) {
        MatchList.results(context) {
            MatchList.ordered(words, catalog.search(words).filter { it.mergedWith == null })
        }
    }

    private companion object {
        /** Those that have to be asked twice, or wait their turn, may take a while. */
        val PATIENCE = 20.seconds
    }
}
