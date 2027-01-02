package neiro.track

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.data.track.TrackerManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import neiro.trackers.siteOf
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore

/**
 * What the user said to the two questions about tracking: which trackers the library is tracked on, and whether series
 * are matched with MangaBaka. Each may not have been asked yet, which counts as no. Where he said no to the first he is
 * asked about each series, as long as [asksToTrack].
 */
@Inject
@SingleIn(AppScope::class)
class TrackingAnswers(private val preferences: PreferenceStore, private val trackerManager: TrackerManager) {

    /** The answer for each tracker, by its id. */
    private val library = preferences.getObjectFromString(
        key = "pref_neiro_track_library",
        defaultValue = emptyMap(),
        serializer = { Json.encodeToString(it) },
        deserializer = { Json.decodeFromString<Map<Long, Boolean>>(it) },
    )

    private val mangaBaka = preferences.getBoolean("pref_neiro_match_mangabaka", false)

    /** Whether the popup about a series may come by itself. */
    val asksToTrack: Preference<Boolean> = preferences.getBoolean("pref_neiro_ask_to_track", true)

    private val mutableChosen = MutableStateFlow(0)

    /** How often he picked series himself in place of an answer to the first question. */
    val chosen: StateFlow<Int> = mutableChosen.asStateFlow()

    /** Something of all this is another now. */
    val changes: Flow<Unit> =
        combine(library.changes(), mangaBaka.changes(), asksToTrack.changes()) { _, _, _ -> }

    /** The trackers the library is tracked on, by their ids, also while the user is logged out there. */
    val trackedOn: Flow<Set<Long>> = library.changes().map { yes(it) }.distinctUntilChanged()

    /** Whether MangaBaka may be asked; null while the user wasn't. */
    val matches: Flow<Boolean?> = mangaBaka.changes().map { matchesOrNull() }.distinctUntilChanged()

    /** What is still to be asked. A login that is renewed asks nothing. */
    val open: Flow<Questions> = combine(trackerManager.loggedInTrackersFlow(), library.changes(), matches) { _, _, _ ->
        openNow()
    }.distinctUntilChanged()

    /** [trackers] have no answer yet, by their ids; [asksMangaBaka] comes first. */
    data class Questions(val trackers: List<Long>, val asksMangaBaka: Boolean) {
        val isAny: Boolean get() = trackers.isNotEmpty() || asksMangaBaka
    }

    fun trackedOn(): Set<Long> = yes(library.get())

    /**
     * The trackers he may be asked about for a series, by their ids: those the library isn't tracked on, or all he
     * answered for, as with [isTrackedToo]. None is asked about before the question whether the library is tracked there.
     */
    fun askedAbout(isTrackedToo: Boolean): Set<Long> =
        if (asksToTrack.get()) library.get().filterValues { !it || isTrackedToo }.keys else emptySet()

    fun matchesWithMangaBaka(): Boolean = mangaBaka.get()

    fun openNow(): Questions {
        val own = ownTrackers().map { it.id }
        val answered = library.get().keys
        return Questions(own.filter { it !in answered }, own.isNotEmpty() && !mangaBaka.isSet())
    }

    /** The question about the library for all trackers it isn't tracked on, answered or not. */
    fun notTracked(): Questions {
        val on = trackedOn()
        return Questions(ownTrackers().map { it.id }.filter { it !in on }, asksMangaBaka = false)
    }

    private fun matchesOrNull(): Boolean? = mangaBaka.get().takeIf { mangaBaka.isSet() }

    private fun yes(answers: Map<Long, Boolean>): Set<Long> = answers.filterValues { it }.keys

    /** Those the user is logged in to, without the ones that link by themselves. */
    fun ownTrackers(): List<Tracker> = trackerManager.loggedInTrackers().filter { siteOf(it.id) != null }

    /** He picked series himself where the question was, which is Ask first to that. */
    internal fun choseSeries() {
        setLibrary(openNow().trackers, false)
        asksToTrack.set(true)
        mutableChosen.update { it + 1 }
    }

    internal fun setLibrary(trackers: Collection<Long>, isTracked: Boolean) = synchronized(library) {
        library.set(library.get() + trackers.associateWith { isTracked })
    }

    internal fun setMangaBaka(isUsed: Boolean) = mangaBaka.set(isUsed)

    /**
     * Makes answers of Start tracking and Match other trackers, which these took the place of in 0.21.3.48, also when
     * they come from a backup.
     */
    fun carryOld() {
        val start = preferences.oldStart()
        val match = preferences.oldMatch()
        // Off asked nothing, and looked up nothing at all
        val isOff = start.get() == "OFF"
        if (start.isSet()) {
            setLibrary(ownTrackers().map { it.id }, start.get() == "AUTOMATIC")
            asksToTrack.set(!isOff)
        }
        if (match.isSet() || isOff) setMangaBaka(match.get() && !isOff)
        if (start.isSet()) start.delete()
        if (match.isSet()) match.delete()
    }

    companion object {
        /** Whether [carryOld] has anything to do. */
        fun hasOld(preferences: PreferenceStore): Boolean =
            preferences.oldStart().isSet() || preferences.oldMatch().isSet()

        /** Deletes what earlier versions found for the page, had in line or were at, all kept differently now. */
        fun deleteOld(preferences: PreferenceStore) = OLD.forEach {
            val old = preferences.getString(Preference.appStateKey(it), "")
            if (old.isSet()) old.delete()
        }

        private val OLD = listOf(
            // Until 0.21.3.47
            "neiro_tracking_found",
            "neiro_auto_tracking_waiting",
            // Until 0.21.3.49
            "neiro_tracking_matches",
            "neiro_tracking_library",
            "neiro_metadata_refresh",
            "neiro_metadata_refresh_failed",
        )

        private fun PreferenceStore.oldStart() = getString("pref_neiro_start_tracking", "")
        private fun PreferenceStore.oldMatch() = getBoolean("pref_neiro_match_trackers", false)
    }
}
