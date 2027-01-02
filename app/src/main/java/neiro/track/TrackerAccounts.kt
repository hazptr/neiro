package neiro.track

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.domain.track.service.TrackPreferences
import eu.kanade.tachiyomi.data.track.EnhancedTracker
import eu.kanade.tachiyomi.data.track.RefreshResult
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.data.track.TrackerManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import mihon.core.metro.AppCoroutineScope
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/** The user's accounts on the trackers as they are shown: his name there, and whether the site has a check for him. */
@Inject
@SingleIn(AppScope::class)
class TrackerAccounts(
    private val trackerManager: TrackerManager,
    private val logins: Logins,
    private val preferences: TrackPreferences,
    preferenceStore: PreferenceStore,
    @AppCoroutineScope private val scope: CoroutineScope,
) {
    /** When each last answered, by its tracker's id, in milliseconds. */
    private val asked = preferenceStore.getObjectFromString(
        key = Preference.appStateKey("neiro_tracker_accounts_asked"),
        defaultValue = emptyMap(),
        serializer = { Json.encodeToString(it) },
        deserializer = { Json.decodeFromString<Map<Long, Long>>(it) },
    )

    private val animePlanet: AnimePlanet? get() = trackerManager.trackers.firstNotNullOfOrNull { it as? AnimePlanet }

    /** At once, and when a name or a check may be another. */
    val changes: Flow<Unit>
        get() = merge(
            combine(trackerManager.trackers.map { preferences.trackDisplayUsername(it).changes() }) {},
            combine(listOfNotNull(animePlanet?.needsCheckFlow)) {},
        )

    fun nameOn(trackerId: Long): String =
        trackerManager.get(trackerId)?.let { preferences.trackDisplayUsername(it).get() }.orEmpty()

    fun needsCheck(trackerId: Long): Boolean = animePlanet?.let { it.id == trackerId && it.needsCheck } == true

    /** Has the sites say his name and how he scores, at most once a day each that answers. */
    fun refresh(now: Instant = Clock.System.now()) {
        logins.own().filter {
            !needsCheck(it.id) && now - Instant.fromEpochMilliseconds(asked.get()[it.id] ?: 0) >= OFTEN
        }.mapNotNull { trackerManager.get(it.id) }.filterNot { it.isRefreshingFlow.value }.forEach { tracker ->
            scope.launch { if (refreshed(tracker)) answered(tracker.id, now) }
        }
    }

    /** Whether the site of [tracker] answered. Mihon only tells by a flow. */
    private suspend fun refreshed(tracker: Tracker): Boolean = coroutineScope {
        val result = async(start = CoroutineStart.UNDISPATCHED) { tracker.refreshResultFlow.first() }
        tracker.refreshUser()
        result.await() is RefreshResult.Success
    }

    private fun answered(trackerId: Long, now: Instant) {
        synchronized(asked) { asked.set(asked.get() + (trackerId to now.toEpochMilliseconds())) }
        logins.taken(trackerId)
    }

    private companion object {
        val OFTEN = 1.days
    }
}
