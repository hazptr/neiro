package neiro.track

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.positionInRoot
import eu.kanade.tachiyomi.data.track.EnhancedTracker
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.data.track.TrackerManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import neiro.look.ListUnfolds
import neiro.look.UnfoldSlot
import neiro.trackers.siteOf

/** What a tap beside the popup does: with [isAll] nothing but close it. */
internal enum class TapBeside(val closes: Boolean, val isAll: Boolean) {
    CLOSES(closes = true, isAll = true),

    /** He asked for none, or doesn't see it: the tap does what it does too. */
    CLOSES_TOO(closes = true, isAll = false),
    NOTHING(closes = false, isAll = false),
    ;

    companion object {
        fun of(isOpen: Boolean, isUnasked: Boolean, isSeen: Boolean) = when {
            !isOpen -> NOTHING
            isUnasked || !isSeen -> CLOSES_TOO
            else -> CLOSES
        }
    }
}

/** What the popup under the cover is for. */
sealed interface TrackPopup {

    /** Whether the series is to be tracked on [trackerIds]: these may come by themselves. */
    sealed interface Question : TrackPopup {
        val trackerIds: List<Long>

        /** Those too it may go on yet. */
        val all: List<Long> get() = trackerIds
    }

    /** Its ids lead to [trackerIds], and MangaBaka is still asked for those on [looking]. */
    data class Named(override val trackerIds: List<Long>, val looking: List<Long> = emptyList()) : Question {
        override val all get() = trackerIds + looking
    }

    /** Whether [match] is the series. */
    data class Same(val match: Match, override val trackerIds: List<Long>) : Question

    /** One of [all]. */
    data class Status(val all: List<ListStatus>) : TrackPopup

    data object Score : TrackPopup
}

/** [tracking] on its series' page, and what the user has open of it: kept while the screen turns. */
@Stable
class PageTracking internal constructor(
    val tracking: SeriesTracking,
    private val trackerManager: TrackerManager,
    private val scope: CoroutineScope,
    val state: StateFlow<TrackState?> = tracking.state,
) {
    /** The page is drawn and still, and what is known may come in. */
    var isIn by mutableStateOf(false)
        private set

    /** What the popup shows, also while it closes. */
    var popup: TrackPopup? by mutableStateOf(null)
        private set
    var isOpen by mutableStateOf(false)
        private set

    /** It came by itself, and holds nobody who goes back. */
    var isUnasked by mutableStateOf(false)
        private set

    /** The list, while that is open. */
    var matches: MatchList? by mutableStateOf(null)
        private set

    /** He was asked already since the page is open. */
    var hasAsked = false
        private set

    /** Whether to remove tracking is asked. */
    var isStopping by mutableStateOf(false)
    private var listing: CoroutineScope? = null

    fun start() {
        if (isIn) return
        isIn = true
        tracking.start()
    }

    /** The page is left for good, by Back if the popup is still open. */
    fun close() {
        answered()
        if (isIn) tracking.close()
    }

    internal fun open(popup: TrackPopup, isUnasked: Boolean) {
        this.popup = popup
        this.isUnasked = isUnasked
        isOpen = true
        if (popup !is TrackPopup.Question) return
        hasAsked = true
        // One that came by itself counts once it was seen, or answered
        if (!isUnasked) tracking.asked(popup.trackerIds)
    }

    /** What the open popup asks by itself, null for nothing. */
    internal val question: TrackPopup.Question?
        get() = (popup as? TrackPopup.Question)?.takeIf { isOpen && isUnasked }

    /** MangaBaka said more: the open popup asks [now]. */
    internal fun update(now: TrackPopup.Named) {
        popup = now
    }

    /** The user did something about the [question], if only by closing it. */
    internal fun answered() {
        question?.let { tracking.asked(it.all) }
    }

    internal fun shut() {
        isOpen = false
    }

    internal fun gone() {
        if (!isOpen) popup = null
    }

    fun openList() {
        if (listing != null) return
        answered()
        // Under the list the popup is there because he left it
        isUnasked = false
        val scope = CoroutineScope(scope.coroutineContext + Job(scope.coroutineContext[Job]))
        listing = scope
        matches = tracking.list(scope)
    }

    /** The list goes, and with it the popup it was opened from. */
    fun closeList() {
        listing?.cancel()
        listing = null
        matches = null
        shut()
    }

    /** Asks for the status, and [opens] with what there is to pick from; without any it's up to [orElse]. */
    fun askStatus(opens: (TrackPopup) -> Unit, orElse: () -> Unit) {
        val _ = scope.launch {
            val all = withContext(Dispatchers.Default) { tracking.statuses() }
            if (all.isEmpty()) orElse() else opens(TrackPopup.Status(all))
        }
    }

    fun tracker(id: Long): Tracker? = trackerManager.get(id)

    /** Those of the user's that [match] has the series on. */
    internal fun trackersOf(match: Match): List<Tracker> =
        trackerManager.loggedInTrackers().filter { siteOf(it.id) in match.ids }

    internal fun namesOf(ids: List<Long>): List<String> = ids.mapNotNull { tracker(it)?.name }

    /** Whether the user picks its entry on any of [tracks]; else its source does. */
    internal fun isPicked(tracks: List<Long>) = tracks.any { tracker(it) !is EnhancedTracker }

    /** Whether any of [tracks] takes a score. */
    internal fun hasScore(tracks: List<Long>) = tracks.any { tracker(it)?.getScoreList()?.isNotEmpty() == true }
}

/** Where things stand under the cover, and how they come and go there. [hasRow]: there is room for the row from the start. */
@Stable
internal class TrackSlot(hasRow: Boolean, private val foot: () -> Float, private val bar: () -> Int) {
    /** Nothing has opened yet, unless the popup was open before the page was made anew. */
    private var isNew = true

    val row = UnfoldSlot(hasRow)

    /** How high the row is, and the popup, which starts at [openAt], in pixels. */
    var closed = 0
    var open = 0
    var openAt = 0

    /** Where the slot is on the screen. */
    var at: LayoutCoordinates? = null

    /** Whether any of the popup is in sight, between the bar at the screen's top and its foot. */
    val isSeen: Boolean
        get() {
            val at = at?.takeIf { it.isAttached } ?: return false
            val top = at.positionInRoot().y
            return top + open > bar() && top + openAt < at.findRootCoordinates().size.height - foot()
        }

    /** The popup, which stands over the row and pushes on what is under it. */
    inner class PopupPart(share: Float) : ListUnfolds.Part(share) {
        override fun height(list: ListUnfolds) = (open - closed).coerceAtLeast(0)

        override fun isOver(index: Int) = true

        // Its start stays in sight
        override fun over(): Float {
            val at = at?.takeIf { it.isAttached } ?: return 0f
            val top = at.positionInRoot().y
            val screen = at.findRootCoordinates().size.height
            return minOf(top + open - (screen - foot()), top + openAt - bar()).coerceAtLeast(0f)
        }
    }

    private var part: PopupPart? = null

    /** The popup, by [move], as [page] has it open or not. */
    fun move(page: PageTracking, move: (ListUnfolds.Part, Boolean, () -> Unit) -> Unit) {
        isNew = false
        val part = part ?: PopupPart(if (page.isOpen) 0f else 1f).also { part = it }
        move(part, page.isOpen, page::gone)
    }

    /** How much of the popup is in sight; all of one that was open before the page was made anew. */
    fun share(page: PageTracking): Float = partOf(page).share

    private fun partOf(page: PageTracking) = part ?: PopupPart(if (page.isOpen) 1f else 0f).also { part = it }

    /** Has a page made anew with the popup open go up in [unfolds] as if it had opened there, once it is laid out. */
    suspend fun raise(page: PageTracking, unfolds: () -> ListUnfolds) {
        if (!isNew || !page.isOpen) return
        isNew = false
        // The bars may come a frame later
        repeat(RAISING_FRAMES) {
            withFrameNanos {}
            if (page.isOpen) unfolds().raise(partOf(page))
        }
    }

    private companion object {
        const val RAISING_FRAMES = 4
    }
}
