package neiro.home

import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.layout.PinnableContainer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import eu.kanade.tachiyomi.ui.home.TopLevelRoute
import neiro.look.LookMotion
import neiro.look.TabFill
import neiro.look.eachFrame
import kotlin.math.roundToInt

/**
 * A change of tab by tap: [pager] goes to the new page at once, but the page [left] stays over it until that one is
 * whole, and then fades off it.
 */
@Stable
internal class TabTurn(private val pager: PagerState) {
    /** The page that was there, while it is still seen. */
    var left by mutableStateOf<TopLevelRoute?>(null)
        private set

    /** How much of it is seen, 1 while the new one is built. */
    var seen by mutableFloatStateOf(0f)
        private set

    /** How far behind its place the mark of Home's [HomeWords] is, in words. */
    var behind by mutableFloatStateOf(0f)
        private set

    private class Page(val container: PinnableContainer?, val fill: TabFill)

    private val built = mutableMapOf<TopLevelRoute, Page>()
    private var pin: PinnableContainer.PinnedHandle? = null

    /** [tab]'s page is there; the pager keeps it while it shows or its [container] is pinned. */
    fun add(tab: TopLevelRoute, container: PinnableContainer?, fill: TabFill) {
        built[tab] = Page(container, fill)
    }

    fun remove(tab: TopLevelRoute) {
        val _ = built.remove(tab)
    }

    /** Before the pager goes [from] one page [to] another. One still on the way turns round, or on, from where it is. */
    fun start(from: TopLevelRoute?, to: TopLevelRoute, words: List<TopLevelRoute>) {
        if (from == null || from == to) return
        val (stays, share) = when {
            to == left -> from to 1 - seen
            left != null && seen > 0.5f -> left to 1f
            else -> from to 1f
        }
        show(stays, share)
        val word = words.indexOf(to)
        if (word >= 0) behind = if (from in words) behind + words.indexOf(from) - word else 0f
        // The pager lays its pages out before the next frame would tell them
        Snapshot.sendApplyNotifications()
    }

    /** Lets go of the page [left] once [to] is whole, or after [MOST_MS], or for a swipe. */
    suspend fun run(to: TopLevelRoute, motion: LookMotion) {
        if (left == null) return
        var began = 0L
        while (built[to]?.fill?.isWhole != true && !pager.isScrollInProgress) {
            val now = withFrameNanos { it }
            if (began == 0L) began = now
            if (now - began >= MOST_MS * 1_000_000) break
        }
        eachFrame { millis ->
            seen = if (pager.isScrollInProgress) 0f else (seen - millis / LookMotion.PAGE_MS).coerceAtLeast(0f)
            seen > 0f
        }
        end()
    }

    suspend fun slideWords(motion: LookMotion) {
        if (behind != 0f) motion.slide(behind, 0f) { behind = it }
    }

    fun end() = show(null, 0f)

    private fun show(tab: TopLevelRoute?, share: Float) {
        // The next one first: it may be the same
        val next = built[tab]?.container?.pin()
        pin?.release()
        pin = next
        left = tab.takeIf { next != null }
        seen = share
    }

    private var pages: LayoutCoordinates? = null

    /** Goes on the pager. */
    val on: Modifier = Modifier.onPlaced { pages = it }

    /** The page of [tab]. The pager has put the one [left] aside, next to those it shows and not where its index is. */
    fun page(tab: TopLevelRoute): Modifier = Modifier.layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        layout(placeable.width, placeable.height) {
            val stays = tab == left
            val here = coordinates?.takeIf { stays }
            val aside = here?.let { page -> pages?.takeIf { it.isAttached }?.localPositionOf(page) } ?: Offset.Zero
            placeable.placeWithLayer(-aside.x.roundToInt(), 0, zIndex = if (stays) 1f else 0f) {
                alpha = if (tab == left) seen else 1f
            }
        }
    }

    /** Whether [tab]'s page is already seen through, so what it lies over is meant by a touch. */
    fun isGoing(tab: TopLevelRoute): Boolean = tab == left && seen < 1f

    /** Where Home's [words] stand when the pager is [at] a place among them: they come and go with their page. */
    fun wordsAt(at: Float, words: List<TopLevelRoute>): Float {
        val stood = words.indexOf(left)
        return if (stood >= 0 && (seen == 1f || at !in words)) stood.toFloat() else at
    }

    fun wordsSeen(at: Float, words: List<TopLevelRoute>): Float = when {
        left == null || (left in words && at in words) -> 1f
        left in words -> seen
        else -> 1 - seen
    }

    /** Where their mark is, which goes at once. */
    fun markAt(at: Float, words: List<TopLevelRoute>): Float =
        behind + if (at in words) at else wordsAt(at, words)

    private operator fun List<TopLevelRoute>.contains(at: Float): Boolean = at in 0f..lastIndex.toFloat()

    private companion object {
        /** With the frames round it and the fade, the new page is there 300 ms after the tap. */
        const val MOST_MS = 200L
    }
}

/** Tells [turn] of the page of [tab] this is on. */
@Composable
internal fun TurnsWith(turn: TabTurn, tab: TopLevelRoute, fill: TabFill) {
    val container = LocalPinnableContainer.current
    DisposableEffect(turn, tab, container, fill) {
        turn.add(tab, container, fill)
        onDispose { turn.remove(tab) }
    }
}
