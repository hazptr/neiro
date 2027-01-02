package neiro.track

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import eu.kanade.domain.track.model.AutoTrackState
import eu.kanade.domain.track.service.TrackPreferences
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn

/** What is sent to the trackers of what he reads: chapters he [reads], and those he [marks] as read. */
enum class ProgressSent(val reads: Boolean, val marks: AutoTrackState) {
    ALWAYS(true, AutoTrackState.ALWAYS),
    ASK_WHEN_MARKED(true, AutoTrackState.ASK),
    ONLY_READ(true, AutoTrackState.NEVER),
    NEVER(false, AutoTrackState.NEVER),

    // Not offered: only kept for who has it from two settings
    ONLY_MARKED(false, AutoTrackState.ALWAYS),
    ONLY_ASK(false, AutoTrackState.ASK),
    ;

    companion object {
        val offered = listOf(ALWAYS, ASK_WHEN_MARKED, ONLY_READ, NEVER)

        fun of(reads: Boolean, marks: AutoTrackState) = entries.first { it.reads == reads && it.marks == marks }
    }
}

/** All the page of the trackers shows. */
@Immutable
data class TrackingSettingsState(
    /** His trackers, those first that are logged out. */
    val own: List<Own>,
    /** Null for nothing, or while it isn't known yet. */
    val toDo: ToDo?,
    /** The questions after a login are open: what they are about isn't set here yet. */
    val isAsking: Boolean,
    /** Those of [own] that new series are added on, none when that is off. */
    val addsOn: Set<Long>,
    /** Whether he is asked about a series that isn't added by itself. */
    val asks: Boolean,
    val progress: ProgressSent,
    val isMatched: Boolean,
) {
    /** A tracker of his, and [account], his name there. [needsCheck]: its site wants to know that he is human. */
    data class Own(val id: Long, val name: String, val account: String, val isLost: Boolean, val needsCheck: Boolean)

    sealed interface ToDo {
        data class Running(val state: ScanState.Running) : ToDo
        data class ToCheck(val count: Int) : ToDo

        /** [count] series he has begun are on none of his trackers. */
        data class NotOn(val count: Int) : ToDo
    }
}

/** What the page of the trackers shows, and what a tap there sets. */
class TrackingSettingsModel(
    private val logins: Logins,
    private val answers: TrackingAnswers,
    private val scan: LibraryScan,
    private val accounts: TrackerAccounts,
    private val preferences: TrackPreferences,
    untracked: Untracked,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

    private val toDo: Flow<TrackingSettingsState.ToDo?> =
        // The others don't wait for the count
        combine(scan.state, untracked.count.onStart { emit(0) }) { scan, notOn -> toDo(scan, notOn) }
            .onStart { emit(null) }

    private val isSet = combine(
        answers.changes,
        preferences.autoUpdateTrack.changes(),
        preferences.autoUpdateTrackOnMarkRead.changes(),
    ) { _, _, _ -> }

    val state: StateFlow<TrackingSettingsState> =
        combine(logins.changes, logins.lost, accounts.changes, isSet, toDo) { _, lost, _, _, toDo -> now(lost, toDo) }
            .flowOn(dispatcher)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), now(lost = emptyList(), toDo = null))

    private fun now(lost: List<Logins.Lost>, toDo: TrackingSettingsState.ToDo?): TrackingSettingsState {
        val isLost = lost.mapTo(HashSet()) { it.id }
        val own = lost.map { TrackingSettingsState.Own(it.id, it.name, "", isLost = true, needsCheck = false) } +
            logins.own().filter { it.id !in isLost }.map {
                TrackingSettingsState.Own(it.id, it.name, accounts.nameOn(it.id), false, accounts.needsCheck(it.id))
            }
        val isAsking = answers.openNow().isAny
        return TrackingSettingsState(
            own = own,
            toDo = toDo.takeIf { own.isNotEmpty() && !isAsking },
            isAsking = isAsking,
            addsOn = answers.trackedOn().intersect(own.mapTo(HashSet()) { it.id }),
            asks = answers.asksToTrack.get(),
            progress = ProgressSent.of(preferences.autoUpdateTrack.get(), preferences.autoUpdateTrackOnMarkRead.get()),
            isMatched = answers.matchesWithMangaBaka(),
        )
    }

    private fun toDo(scan: ScanState, notOn: Int): TrackingSettingsState.ToDo? = when {
        scan is ScanState.Running -> TrackingSettingsState.ToDo.Running(scan)

        scan is ScanState.Over && scan.ready + scan.toCheck > 0 ->
            TrackingSettingsState.ToDo.ToCheck(scan.ready + scan.toCheck)

        notOn > 0 -> TrackingSettingsState.ToDo.NotOn(notOn)

        else -> null
    }

    /** The page was opened. */
    fun opened() = accounts.refresh()

    /** New series are added by themselves where their source names them, and he is asked about the others; or none is. */
    fun setAdds(isOn: Boolean) {
        answers.asksToTrack.set(true)
        val now = state.value
        when {
            // Also where he is logged out, or it would begin again with the login
            !isOn -> answers.trackedOn().let { if (it.isNotEmpty()) scan.trackLibrary(it, false) }

            now.addsOn.isEmpty() -> scan.trackLibrary(now.own.map { it.id }, true)
        }
    }

    /** New series are added on [trackers] only. */
    fun setAddsOn(trackers: Set<Long>) {
        val now = state.value
        val (on, off) = now.own.map { it.id }.filter { (it in trackers) != (it in now.addsOn) }
            .partition { it in trackers }
        if (off.isNotEmpty()) scan.trackLibrary(off, false)
        if (on.isNotEmpty()) scan.trackLibrary(on, true)
    }

    fun setProgress(sent: ProgressSent) {
        preferences.autoUpdateTrack.set(sent.reads)
        preferences.autoUpdateTrackOnMarkRead.set(sent.marks)
    }

    fun setMatched(isOn: Boolean) = scan.matchWithMangaBaka(isOn)

    /** Looks for the series that are on no tracker. */
    fun add() = scan.start()
}
