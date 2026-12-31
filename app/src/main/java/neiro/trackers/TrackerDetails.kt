package neiro.trackers

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.data.track.comick.toHid
import eu.kanade.tachiyomi.data.track.myanimelist.MyAnimeListApi
import eu.kanade.tachiyomi.network.HttpException
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.serialization.SerializationException
import logcat.LogPriority
import neiro.details.Origin
import neiro.network.NetworkErrors
import neiro.track.MangaBakaCatalog
import neiro.track.Refusal
import neiro.trackers.SiteHttp.Companion.asNeiro
import okhttp3.Dns
import okhttp3.Headers.Companion.headersOf
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.domain.track.model.Track
import java.io.IOException
import kotlin.time.Duration.Companion.minutes

/** What the trackers say about a series, asked only when it is called. */
@Inject
@SingleIn(AppScope::class)
class TrackerDetails(
    private val trackers: TrackerManager,
    private val network: NetworkHelper,
    private val catalog: MangaBakaCatalog,
    private val getManga: GetManga,
    private val sources: SourceManager,
) {
    internal sealed interface Answer {
        data class Found(val details: Details) : Answer

        /** The site has no such series or won't tell, or its source is gone. */
        data object None : Answer

        /** It may work another time. [isUnreached]: it couldn't be reached. */
        data class Failed(val isUnreached: Boolean) : Answer
    }

    private val public by lazy { SiteHttp(network.client.asNeiro()) }

    // Each site counts for itself, but none is asked that often
    private val sites: Map<Long, DetailsSite> by lazy {
        with(trackers) {
            mapOf(
                myAnimeList.id to MyAnimeListDetails(
                    // It turned away apps that said who they are
                    SiteHttp(
                        network.client,
                        headersOf("X-MAL-CLIENT-ID", MyAnimeListApi.authUrl().getQueryParameter("client_id").orEmpty()),
                    ),
                ),
                // It takes 30 a minute, and the tracker's own requests up to 25
                aniList.id to AniListDetails(network.client.asNeiro(permits = 10, period = 1.minutes)),
                kitsu.id to KitsuDetails(network.client.asNeiro()),
                shikimori.id to ShikimoriDetails(network.client.asNeiro()),
                bangumi.id to BangumiDetails(public) {
                    if (bangumi.isLoggedIn && bangumi.restoreToken() != null) asUser(bangumi.interceptor) else null
                },
                mangaUpdates.id to MangaUpdatesDetails(public),
                hikka.id to HikkaDetails(public),
                mangaBaka.id to MangaBakaDetails(catalog),
                animePlanet.id to AnimePlanetDetails(animePlanet::page),
                comick.id to ComickDetails(asUser(comick.interceptor), Long::toHid),
                kavita.id to KavitaDetails(
                    SiteHttp(kavita.client.newBuilder().dns(Dns.SYSTEM).addInterceptor(kavita.interceptor).build()),
                ),
            )
        }
    }

    private fun asUser(login: Interceptor) =
        SiteHttp(network.client.asNeiro().newBuilder().addInterceptor(login).build())

    /** Whether [trackerId] can be asked now. Most take no login for this, and are asked the same with one. */
    fun canAnswer(trackerId: Long): Boolean {
        val tracker = trackers.get(trackerId) ?: return false
        return when (tracker) {
            trackers.komga, trackers.kavita, trackers.suwayomi -> tracker.isLoggedIn

            // Its requests break off hard without a token
            trackers.comick -> tracker.isLoggedIn && trackers.comick.restoreToken() != null

            else -> true
        }
    }

    /** What the site of [link] says about its series. Null when it is to be left out, as it wants a login for that. */
    internal suspend fun of(link: Track): Answer? {
        val sourceId = getManga.await(link.mangaId)?.source ?: return Answer.None
        return of(link.trackerId, Place(link.remoteId, link.remoteUrl, sourceId))
    }

    /** The same for a series that isn't tracked there. */
    internal suspend fun of(trackerId: Long, at: Place): Answer? = of(trackerId) { at }

    /** The same where its place has to be asked for first; null for none. */
    internal suspend fun of(trackerId: Long, find: suspend () -> Place?): Answer? = try {
        val at = if (canAnswer(trackerId)) find() else return null
        at?.let { site(trackerId, it.sourceId)?.details(it) }?.let(Answer::Found) ?: Answer.None
    } catch (e: IOException) {
        failed(e)
    } catch (e: HttpException) {
        failed(e)
    } catch (e: SerializationException) {
        failed(e)
    }

    /** Null when it isn't there to be asked: its source is gone, or has no server's address. */
    private suspend fun site(trackerId: Long, sourceId: Long): DetailsSite? {
        sites[trackerId]?.let { return it }
        val source = sources.get(sourceId) as? HttpSource ?: return null
        val url = source.baseUrl.trimEnd('/')
        if (url.toHttpUrlOrNull() == null) return null
        return when (trackerId) {
            trackers.komga.id -> KomgaDetails(url, SiteHttp(source.client, source.headers))
            trackers.suwayomi.id -> SuwayomiDetails(url, source.client)
            else -> null
        }
    }

    private fun failed(e: Exception): Answer? {
        logcat(LogPriority.WARN, e) { "No details from a tracker" }
        return when (Refusal.of(e)) {
            Refusal.LoggedOut -> null
            is Refusal.No -> Answer.None
            null -> Answer.Failed(NetworkErrors.isUnreached(e))
        }
    }
}

/** Whether what is [from] a tracker is on the user's own server, which wants the login its source has. */
internal fun TrackerManager.isOwnServer(from: Origin): Boolean =
    listOf(komga, kavita, suwayomi).any { Origin.tracker(it.id) == from }
