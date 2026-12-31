package neiro.track

import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.domain.source.interactor.GetIncognitoState
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.util.system.isOnline
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transform
import neiro.data.db.NeiroDb
import neiro.library.HiddenSeries
import neiro.library.SeriesKey
import neiro.network.networkChanges
import neiro.series.SeriesSettings
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.source.local.LocalSource
import kotlin.time.Duration.Companion.seconds

/** The started series of the library that are on none of the user's trackers and may be: what a [LibraryScan] is for. */
@Inject
@SingleIn(AppScope::class)
class Untracked(
    context: Context,
    private val db: NeiroDb,
    trackerManager: TrackerManager,
    seriesSettings: SeriesSettings,
    sourcePreferences: SourcePreferences,
    private val incognito: GetIncognitoState,
    said: TrackingAnswers,
    private val finder: TrackFinder,
    preferenceStore: PreferenceStore,
) {
    /** Whether the user answered the line that recommends a scan, whose first step was called Refresh metadata once. */
    private val isAnswered = preferenceStore.getBoolean(
        Preference.appStateKey("neiro_metadata_refresh_answered"),
        false,
    )

    /** How many they are. */
    val count: Flow<Int> = merge(
        db.followed("manga", "chapter", "manga_track"),
        seriesSettings.changes(),
        trackerManager.loggedInTrackersFlow(),
        HiddenSeries.locked,
        incognito.subscribe(null),
        sourcePreferences.incognitoExtensions.changes(),
    ).conflate().transform {
        emit(count())
        // A library update writes all the time
        delay(BETWEEN_COUNTS)
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

    /**
     * [count] as long as a scan is to be recommended, else 0: until the user answered or there was one, while the library
     * is tracked, and with a connection.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val recommended: Flow<Int> = combine(isAnswered.changes(), said.trackedOn) { isAnswered, on ->
        !isAnswered && on.isNotEmpty()
    }.distinctUntilChanged().flatMapLatest { isRecommended ->
        if (!isRecommended) return@flatMapLatest flowOf(0)
        val isOnline = context.networkChanges().onStart { emit(Unit) }.map { context.isOnline() }
        combine(count, isOnline.distinctUntilChanged()) { count, isOnline -> if (isOnline) count else 0 }
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

    /** The user doesn't want a scan recommended any more, or has one. */
    fun answered() = isAnswered.set(true)

    private suspend fun count(): Int {
        val own = finder.own()
        if (own.isEmpty()) return 0
        val trackers = own.values.joinToString { "${it.id}" }
        val series = db.query(
            """
            SELECT m.id, m.source_id, m.remote_url FROM manga m
            WHERE m.user_favorite_at IS NOT NULL AND m.source_id != ?
            AND NOT EXISTS (SELECT 1 FROM manga_track t WHERE t.manga_id = m.id AND t.tracker_id IN ($trackers))
            AND EXISTS (SELECT 1 FROM chapter c WHERE c.manga_id = m.id AND c.user_read = 1)
            """,
            LocalSource.ID,
        ) { getLong(0)!! to SeriesKey(getLong(1)!!, getString(2)!!) }
        val isIncognito = series.map { it.second.source }.distinct().associateWith { incognito.await(it) }
        return HiddenSeries.awaitNotifiable(series) { it.first }
            .count { (_, key) -> isIncognito[key.source] == false && finder.isOpen(key, own) }
    }

    private companion object {
        val BETWEEN_COUNTS = 1.seconds
    }
}
