package neiro.track

import dev.icerock.moko.resources.StringResource
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.domain.track.service.DelayedTrackingUpdateWorker
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.data.database.models.Track
import eu.kanade.tachiyomi.data.track.BaseTracker
import eu.kanade.tachiyomi.data.track.DeletableTracker
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.data.track.TrackerDependencies
import eu.kanade.tachiyomi.data.track.model.TrackSearch
import eu.kanade.tachiyomi.network.interceptor.CloudflareChallengeQueue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import neiro.network.AsksUser
import neiro.network.CheckNeeded
import neiro.trackers.ANIME_PLANET
import org.jsoup.nodes.Document
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR
import java.io.IOException
import tachiyomi.domain.track.model.Track as DomainTrack

/**
 * Anime-Planet's manga list. The site has no API for other clients, so this speaks its web client's own endpoints with
 * the session the user signs into on the site's login page in a WebView ([AnimePlanetLoginActivity]). The username is
 * kept as the tracker's username and the session's list token as its password.
 */
@Inject
@SingleIn(AppScope::class)
class AnimePlanet(dependencies: TrackerDependencies, json: Json, checks: CloudflareChallengeQueue) :
    BaseTracker(ID, "Anime-Planet", dependencies),
    DeletableTracker {

    companion object {
        // Mihon numbers its trackers from 1 up, so Neiro's stay well clear of them
        const val ID = ANIME_PLANET

        // The site's own status ids
        const val READ = 1L
        const val READING = 2L
        const val DROPPED = 3L
        const val WANT_TO_READ = 4L
        const val STALLED = 5L
        const val WONT_READ = 6L

        // Half stars, 0.5 to 5
        private val SCORE_LIST = listOf("-") + (1..10).map { "${it / 2.0} ★" }
    }

    private val context = dependencies.context

    private val api by lazy { AnimePlanetApi(this, client, json, context, canAsk = { checks.canAsk(AsksUser.here()) }) }

    /** The site had a check that the app couldn't pass, and hasn't answered since. */
    internal val isStopped = trackPreferences.trackAuthExpired(this)

    /** Whether the user, who is logged in, has to pass that check. */
    val needsCheck: Boolean get() = isLoggedIn && isStopped.get()
    val needsCheckFlow: Flow<Boolean> =
        combine(isLoggedInFlow, isStopped.changes()) { isLoggedIn, isStopped -> isLoggedIn && isStopped }

    /** A change he made himself failed for that, and he wasn't told yet. */
    private val isToTell = MutableStateFlow(false)

    /** Each time he is to be told, to one of those who collect it. */
    val tellsOfCheck: Flow<Unit> = isToTell.filter {
        it && isToTell.compareAndSet(expect = true, update = false)
    }.map {}

    fun tellOfCheck() {
        isToTell.value = true
    }

    override fun getLogo(): Int = R.drawable.brand_animeplanet

    override fun getStatusList(): List<Long> = listOf(READING, READ, STALLED, DROPPED, WANT_TO_READ, WONT_READ)

    override fun getStatus(status: Long): StringResource? = when (status) {
        READING -> MR.strings.reading
        READ -> MR.strings.neiro_animeplanet_read
        STALLED -> MR.strings.neiro_animeplanet_stalled
        DROPPED -> MR.strings.dropped
        WANT_TO_READ -> MR.strings.neiro_animeplanet_want_to_read
        WONT_READ -> MR.strings.neiro_animeplanet_wont_read
        else -> null
    }

    override fun getReadingStatus(): Long = READING

    override fun getRereadingStatus(): Long = -1

    override fun getCompletionStatus(): Long = READ

    override fun getScoreList(): List<String> = SCORE_LIST

    override fun indexToScore(index: Int): Double = index / 2.0

    override fun get10PointScore(track: DomainTrack): Double = track.score * 2

    override fun displayScore(track: DomainTrack): String = SCORE_LIST[(track.score * 2).toInt().coerceIn(0, 10)]

    override suspend fun update(track: Track, didReadChapter: Boolean): Track {
        if (track.status != READ && didReadChapter) {
            track.status = if (track.total_chapters > 0 && track.last_chapter_read.toLong() >= track.total_chapters) {
                READ
            } else {
                READING
            }
        }
        return api.update(track)
    }

    override suspend fun bind(track: Track, hasReadChapters: Boolean): Track {
        val entry = api.getEntry(track.remote_id)
        if (entry.status != 0L) return entry.copyTo(track)
        track.status = if (hasReadChapters) READING else WANT_TO_READ
        track.score = 0.0
        return api.update(track)
    }

    override suspend fun search(query: String): List<TrackSearch> = api.search(query)

    /** The site's page of the series at [url], null when there is none. */
    suspend fun page(url: String): Document? = api.page(url)

    override suspend fun listed(track: Track): Track? =
        api.getEntry(track.remote_id).takeIf { it.status != 0L }?.copyTo(track)

    override suspend fun refresh(track: Track): Track {
        val entry = api.getEntry(track.remote_id)
        if (entry.status == 0L) throw IOException(context.stringResource(MR.strings.neiro_animeplanet_not_listed))
        return entry.copyTo(track)
    }

    override suspend fun delete(track: DomainTrack) {
        api.remove(track.remoteId)
    }

    /** Not used: signing in happens on the site's own page, see [AnimePlanetLoginActivity]. */
    override suspend fun login(username: String, password: String) = saveCredentials(username, password)

    /**
     * Takes the session the site's pages hold and sends what waited for it, or throws [AnimePlanetApi.SignedOut] or
     * [CheckNeeded]. For the site's page only.
     */
    @IgnorableReturnValue
    suspend fun signIn(): String = try {
        api.refreshSession(isOnPage = true)
    } finally {
        // Only now is the login stored. Also when the page couldn't be read, but the check is gone
        if (isLoggedIn && !isStopped.get()) sendWaiting()
    }

    /**
     * The site answers again: what waited for that goes there now. Work that found it out itself starts anew, and has what
     * it had put off.
     */
    internal fun sendWaiting() {
        isToTell.value = false
        DelayedTrackingUpdateWorker.setupTask(context)
        AutoTrackingWorker.start(context)
        ScanWorker.start(context)
    }

    override suspend fun updateUserConfig() {
        api.refreshSession()
    }

    override fun logout() {
        super.logout()
        api.clearSession()
    }
}

/** Whether a change of the user's on [tracker] failed with [e] as the site has a check for him, which he is told then. */
internal fun isToldOfCheck(tracker: Tracker, e: Throwable): Boolean {
    if (e !is CheckNeeded || tracker !is AnimePlanet) return false
    tracker.tellOfCheck()
    return true
}
