package neiro.track

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filter
import neiro.look.LookEasing
import kotlin.time.Duration.Companion.milliseconds

/**
 * What the page of the series [mangaId] has about tracking it, besides the trackers it is on: what was found for it
 * ([offer]), in the row under the cover, and in the [tray] while that is open.
 */
@Stable
class PageTracking(private val mangaId: Long, private val auto: AutoTracking, val ask: AskTracking) {

    /** The offer in the row; one that comes in while the page is open is there only after its tray was. */
    var offer: AskOffer? by mutableStateOf(null)
        private set

    /** The user may look for its entries: the row leads to the search when nothing was found. */
    var isTrackable: Boolean by mutableStateOf(false)
        private set

    /** The search the row opened. */
    var search: SearchStart? by mutableStateOf(null)
        private set

    /** What the tray shows, also while it closes. */
    var tray: AskOffer? by mutableStateOf(null)
        private set

    var isOpen by mutableStateOf(false)
        private set

    /** How far the tray is open. */
    var share by mutableFloatStateOf(0f)
        private set

    private var isAsked = false
    private var moves = 0

    /** Before the page is drawn. */
    suspend fun load() {
        isTrackable = ask.isTrackable(mangaId)
        offer = ask.known(mangaId)?.let { ask.offer(mangaId, it, AskedBy.HAND) }
    }

    /** Takes the offer away when it isn't one any more: the series was linked, or left the library. */
    suspend fun check() {
        isTrackable = ask.isTrackable(mangaId)
        if (offer == null && tray == null) return
        if (!ask.isOffered(mangaId)) {
            offer = null
            isOpen = false
        }
    }

    /**
     * The page is there: asks about the series if it is time to, once. It waits until something may come up, as [isFree]
     * says; [move] shows it.
     */
    suspend fun opened(isFree: suspend () -> Boolean, move: suspend () -> Unit) {
        if (isAsked) return
        delay(AFTER_PAGE)
        if (offer == null) delay(UNKNOWN - AFTER_PAGE)
        val found = ask.find(mangaId) ?: return
        while (!isFree()) delay(BUSY)
        if (!ask.comesUp(mangaId, found)) return
        isAsked = true
        open(ask.offer(mangaId, found, AskedBy.OPENING) ?: return, move)
    }

    /** Asks about the series whenever it is added to the library. */
    suspend fun followAdded(isFree: suspend () -> Boolean, move: suspend () -> Unit): Unit =
        auto.added.filter { it == mangaId }.collectLatest {
            val found = ask.find(mangaId) ?: return@collectLatest
            while (!isFree()) delay(BUSY)
            isAsked = true
            open(ask.offer(mangaId, found, AskedBy.ADDING) ?: return@collectLatest, move)
        }

    /** Opens the tray from the row. */
    suspend fun open(move: suspend () -> Unit) = offer?.let { open(it, move) }

    internal suspend fun open(next: AskOffer, move: suspend () -> Unit) {
        if (isOpen) return
        isOpen = true
        tray = next
        try {
            move()
        } finally {
            if (isOpen) {
                share = 1f
                offer = next
            }
        }
    }

    fun track() {
        val tray = tray ?: return
        tray.track(ask)
        answered()
    }

    fun skip() {
        tray?.skip(ask)
        answered()
    }

    /** The series is tracked, or never will be. */
    fun answered() {
        isTrackable = false
        offer = null
        isOpen = false
    }

    fun search() {
        search = SearchStart()
    }

    fun endSearch() {
        search = null
    }

    fun close() {
        isOpen = false
    }

    /** Opens it at once. */
    fun jump() {
        share = 1f
    }

    /** Opens or closes it, as [isOpen] says; [onFrame] follows. */
    suspend fun move(onFrame: () -> Unit = {}) {
        val mine = ++moves
        val to = if (isOpen) 1f else 0f
        try {
            val duration = if (isOpen) OPEN_MS else CLOSE_MS
            animate(share, to, animationSpec = tween(duration, easing = LookEasing)) { value, _ ->
                if (mine != moves) return@animate
                share = value
                onFrame()
            }
        } finally {
            if (mine == moves && !isOpen) {
                share = 0f
                tray = null
            }
        }
    }

    companion object {
        const val OPEN_MS = 300
        const val CLOSE_MS = 240

        /** How long after the page stands a tray opens, and how long that is looked at before anything is asked. */
        val AFTER_PAGE = 450.milliseconds
        val UNKNOWN = 1000.milliseconds
        private val BUSY = 300.milliseconds
    }
}
