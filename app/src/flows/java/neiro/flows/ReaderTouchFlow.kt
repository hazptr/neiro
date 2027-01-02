package neiro.flows

import android.app.Application
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Offset
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import ca.mpreg.webgpuviewer.viewer.ImagePage
import ca.mpreg.webgpuviewer.viewer.ImageViewer
import ca.mpreg.webgpuviewer.viewer.ImageViewerContinuous
import ca.mpreg.webgpuviewer.viewer.ImageViewerContinuousState
import ca.mpreg.webgpuviewer.viewer.ImageViewerState
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.ui.reader.viewer.webtoon.WebtoonFrame
import eu.kanade.tachiyomi.ui.reader.viewer.webtoon.WebtoonRecyclerView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import java.time.Duration
import kotlin.math.pow

/**
 * Touches on the two viewers of the high quality reader and the standard long strip: without the app around them, and
 * without the pictures, which are only drawn on phones. So not a [Flow], but run as one.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [37], application = Application::class, qualifiers = "w411dp-h914dp-420dpi")
class ReaderTouchFlow {
    private val main = shadowOf(Looper.getMainLooper())
    private lateinit var view: View

    private val middle = Offset(540f, 1200f)
    private val low = Offset(540f, 2380f)
    private val up = Offset(0f, -400f)
    private val left = Offset(-500f, 0f)

    private var page = 0
    private var menus = 0
    private var downAt = 0L

    /** All in one, as Compose keeps the clock of the first test in a process. */
    @Test
    fun touches() {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(FRAME))
        aSwipeAfterAStopScrollsOn()
        aStopHoldsTheStrip()
        aStopThatBouncesIsOneStop()
        aBrushOfTheEdgeBeforeASwipeScrolls()
        aDoubleTapZoomsAlsoOutOfAFling()
        aTapAndThenTheWayHomeLeaveTheStripAsItWas()
        pinchesPastTheLimitKeepThePlace()
        pagesThatLoadLeaveThePlaceOfAPinch()
        aPageThatLoadsLeavesTheOneBeingReadBelow1x()
        aPageThatLoadsLeavesTheOneBeingReadRightAfterAPinch()
        shortLastPagesMoveAStripFarOutOnce()
        theSmallestSizeIsTheEnd()
        goingHomeRightAfterATurnKeepsTheNewPage()
        aTouchHeldDuringATurnLeavesThePageWhole()
        whatTheSystemTakesOpensNoMenu()
        aSwipeAfterAStopScrollsTheStandardStripOn()
        aHoldAndADragAfterAStopScrollTheStandardStripOn()
        aStopThatBouncesIsOneStopInTheStandardStrip()
        aDoubleTapZoomsTheStandardStripAlsoOutOfAFling()
        aDoubleTapZoomsTheStandardStrip()
    }

    // Long strip

    private fun aSwipeAfterAStopScrollsOn() {
        val strip = strip()
        for (x in listOf(20f, 540f)) {
            for (by in listOf(up, -up)) {
                val at = Offset(x, 1200f)
                swipe(at, by)
                pass(120)
                tap(at, lasts = 60)
                pass(120)
                strip.scrollsOn(at, by)
            }
        }
    }

    private fun aStopHoldsTheStrip() {
        val strip = strip()
        swipe(middle, up)
        pass(120)
        tap(middle, lasts = 60)
        val stopped = strip.documentY
        pass(SETTLES)
        assertEquals("The place after a stop", stopped, strip.documentY, 1f)
        assertEquals("Menus after a stop", 0, menus)
    }

    private fun aStopThatBouncesIsOneStop() {
        val strip = strip()
        swipe(middle, up)
        pass(40)
        tap(middle, lasts = 16)
        pass(24)
        tap(middle)
        pass(100)
        strip.scrollsOn(middle, up)
    }

    private fun aBrushOfTheEdgeBeforeASwipeScrolls() {
        val strip = strip()
        tap(Offset(6f, 1700f), lasts = 20)
        pass(150)
        strip.scrollsOn(middle, up)
    }

    private fun aDoubleTapZoomsAlsoOutOfAFling() {
        val strip = strip()
        swipe(middle, up)
        pass(120)
        repeat(2) {
            tap(middle)
            pass(100)
        }
        pass(SETTLES)
        assertEquals("The size after a double tap", 2f, strip.scale)
    }

    private fun aTapAndThenTheWayHomeLeaveTheStripAsItWas() {
        // The long way zooms out past the limit, which at the top leaves no room above
        for ((opensAt, way) in listOf(5 to up, 0 to up * 5f)) {
            val strip = strip(opensAt = opensAt)
            val before = strip.documentY
            tap(low)
            pass(120)
            goHome(way)
            assertEquals("The size after a tap and the way home", 1f, strip.scale)
            assertEquals("The place after a tap and the way home", before, strip.documentY, 1f)
        }
    }

    /** In the middle of what is loaded that's where they began, near its ends where a pinch just to the limit leads. */
    private fun pinchesPastTheLimitKeepThePlace() {
        // Of the short ones the strip shows too few to fill the screen at 0.1x
        for (height in listOf(600, 1600, 3000)) {
            for (opensAt in listOf(1, 30, 57)) {
                val case = "after pinches to 0.1x, from page $opensAt of 60, $height high"
                fun pinched(vararg by: Float): Float {
                    val strip = strip(MutableList(60) { height }, opensAt)
                    for (each in by) pinch(each)
                    assertEquals("The size $case", 0.1f, strip.scale, 0.001f)
                    return strip.pageInTheMiddle()
                }
                val soft = pinched(0.1f)
                if (opensAt == 30) assertEquals("The place $case", 30 + middle.y / height, soft, NEAR)
                assertEquals("The place $case, far past it", soft, pinched(0.03f), NEAR)
                assertEquals("The place $case, and again", soft, pinched(0.05f, 0.1f), NEAR)
            }
        }
    }

    /** A page is as high as the screen until it is loaded, and a pinch gets to many that aren't. */
    private fun pagesThatLoadLeaveThePlaceOfAPinch() {
        for (height in listOf(600, 1600, 5000)) {
            val heights = MutableList(60) { HEIGHT }
            val strip = strip(heights, 30)
            heights[30] = height
            heights[31] = height
            strip.scrollBy(0f)
            val before = strip.pageInTheMiddle()
            pinch(0.05f)
            for (loaded in 59 downTo 0) {
                heights[loaded] = height
                strip.scrollBy(0f)
            }
            assertEquals("The place once the pages $height high are loaded", before, strip.pageInTheMiddle(), NEAR)
        }
    }

    /** Zoomed out, but reading on: what is at the top stays, whatever the next page turns out to be. */
    private fun aPageThatLoadsLeavesTheOneBeingReadBelow1x() {
        for (size in listOf(0.8f, 0.5f)) {
            for (height in listOf(600, 10_000)) {
                val heights = MutableList(60) { HEIGHT }
                val strip = strip(heights, 30)
                pinch(size)
                do {
                    down(middle)
                    drag(middle, up * 0.5f)
                    // Held, so that it doesn't go on by itself
                    pass(200)
                    lift(middle + up * 0.5f)
                } while ((HEIGHT - strip.scrollY) * size !in 300f..1100f)
                strip.draw()
                val before = page + strip.scrollY / HEIGHT
                heights[page + 1] = height
                strip.draw()
                val after = page + strip.scrollY / HEIGHT
                assertEquals("The place at ${size}x once the page below is $height high", before, after, 0.001f)
            }
        }
    }

    /** The page still to come lies across the middle, and nothing was scrolled since. */
    private fun aPageThatLoadsLeavesTheOneBeingReadRightAfterAPinch() {
        for (size in listOf(0.8f, 0.5f)) {
            for (height in listOf(600, 10_000)) {
                val heights = MutableList(60) { HEIGHT }
                val strip = strip(heights, 30)
                strip.scrollBy(2000f)
                val next = checkNotNull(strip.getPage(1))
                next.isPlaceholder = true
                pinch(size)
                strip.draw()
                val before = page + strip.scrollY / HEIGHT
                heights[31] = height
                next.isPlaceholder = false
                strip.draw()
                val after = page + strip.scrollY / HEIGHT
                assertEquals("The place right after a pinch to ${size}x, a page $height high in", before, after, 0.001f)
            }
        }
    }

    /** What is missing of the screen once they are in comes from above, where pages are shorter here: all of it at once. */
    private fun shortLastPagesMoveAStripFarOutOnce() {
        for (opensAt in 46..54 step 2) {
            for (height in listOf(300, 600)) {
                val heights = MutableList(60) { if (it <= opensAt) 300 + it * 30 else HEIGHT }
                val strip = strip(heights, opensAt)
                pinch(0.1f)
                strip.draw()
                for (loaded in opensAt + 1 until 60) heights[loaded] = height
                strip.draw()
                val before = strip.pageInTheMiddle()
                strip.draw()
                val after = strip.pageInTheMiddle()
                assertEquals("The place a frame after the pages past $opensAt, $height high", before, after, 0.001f)
            }
        }
    }

    private fun theSmallestSizeIsTheEnd() {
        fun ImageViewerContinuousState.isAt(size: Float, after: String) = assertEquals(
            "The size $after",
            size,
            scale,
            size / 50,
        )
        for (smallest in listOf(0.1f, 1f)) {
            val strip = strip(List(60) { HEIGHT }, 30)
            strip.minScale = smallest
            val before = strip.pageInTheMiddle()
            pinch(0.04f)
            strip.isAt(smallest, "after a pinch past the smallest")
            assertEquals("The place after it", before, strip.pageInTheMiddle(), NEAR)
            pinch(0.5f, 0.8f)
            strip.isAt(smallest * 1.6f, "once the fingers go apart again")

            // Double tap, and drag: 1 in 10 of the size for half of the screen
            pinch(0.04f)
            tap(middle)
            pass(80)
            down(middle)
            drag(middle, up * 2.5f)
            strip.isAt(smallest, "after a drag past the smallest")
            drag(middle + up * 2.5f, -up * 0.5f)
            strip.isAt(smallest * 10f.pow(400f / HEIGHT), "once the finger comes back")
            lift(middle + up * 2f)
            pass(SETTLES)

            // Fingers that go on together take the strip along, and leave it where they lift
            pinch(0.04f)
            val from = strip.pageInTheMiddle()
            pinch(0.5f, pan = up)
            strip.isAt(smallest, "after a pinch that goes on")
            val way = strip.pageInTheMiddle() - from
            assertEquals("The way of fingers that pinched", -up.y * 1.2f / smallest / HEIGHT, way, 0.02f / smallest)
        }
    }

    private fun ImageViewerContinuousState.draw() {
        val _ = javaClass.getDeclaredMethod("captureRenderState").apply { isAccessible = true }.invoke(this)
    }

    /** The page in the middle of the screen, and how much of it is above that. */
    private fun ImageViewerContinuousState.pageInTheMiddle(): Float {
        var ahead = scrollY + middle.y / scale
        var at = 0
        while (true) {
            val height = getPageSlotHeight(getPage(at) ?: break)
            if (ahead < height) return page + at + ahead / height
            ahead -= height
            at++
        }
        return page + at.toFloat()
    }

    /** By [by], from [at]: the strip goes along, and keeps its size. */
    private fun ImageViewerContinuousState.scrollsOn(at: Offset, by: Offset) {
        val before = documentY
        swipe(at, by)
        val way = (before - documentY) / by.y
        pass(SETTLES)
        assertEquals("The size after a swipe by $by at $at", 1f, scale)
        assertTrue("A swipe by $by at $at scrolled $way of its way", way > 0.5f)
    }

    // Page by page

    private fun goingHomeRightAfterATurnKeepsTheNewPage() {
        for (wait in listOf(60L, 140L, 240L)) {
            val pages = pages()
            swipe(Offset(900f, 1200f), left)
            pass(wait)
            goHome(up * 0.3f)
            pages.isWhole(6)
        }
    }

    private fun aTouchHeldDuringATurnLeavesThePageWhole() {
        val pages = pages()
        swipe(Offset(900f, 1200f), left)
        pass(40)
        val moved = left * 0.06f
        down(middle)
        drag(middle, moved)
        pass(900)
        lift(middle + moved)
        pages.isWhole(6)
    }

    private fun ImageViewerState.isWhole(number: Int) {
        pass(SETTLES)
        assertEquals("The page after a turn and a touch", number, page)
        assertEquals("How far the page is off", 0f, pageOffset)
    }

    // Both

    private fun whatTheSystemTakesOpensNoMenu() {
        for (viewer in listOf({ strip() }, { pages() })) {
            val _ = viewer()
            down(low)
            drag(low, Offset(0f, -6f), steps = 1)
            send(MotionEvent.ACTION_CANCEL, low)
            pass(SETTLES)
            assertEquals("Menus after a touch the system took", 0, menus)
        }
    }

    // The standard long strip

    private fun aSwipeAfterAStopScrollsTheStandardStripOn() {
        for (by in listOf(up, -up)) {
            val strip = standardStrip()
            swipe(middle, by)
            pass(120)
            tap(middle, lasts = 60)
            pass(120)
            strip.scrollsOn(by)
        }
    }

    private fun aHoldAndADragAfterAStopScrollTheStandardStripOn() {
        val strip = standardStrip()
        swipe(middle, up)
        pass(120)
        tap(middle, lasts = 60)
        pass(120)
        strip.scrollsOn(up, held = 600)
    }

    private fun aStopThatBouncesIsOneStopInTheStandardStrip() {
        val strip = standardStrip()
        swipe(middle, up)
        pass(40)
        tap(middle, lasts = 16)
        pass(24)
        tap(middle)
        pass(100)
        strip.scrollsOn(up)
    }

    /** By [by], after the finger was [held] still, and can be stopped again: the strip keeps its size, and no menu opens. */
    private fun WebtoonRecyclerView.scrollsOn(by: Offset, held: Long = 0) {
        val before = computeVerticalScrollOffset()
        down(middle)
        pass(held)
        drag(middle, by)
        lift(middle + by)
        val way = (before - computeVerticalScrollOffset()) / by.y
        pass(120)
        tap(middle)
        pass(SETTLES)
        assertEquals("Menus after a swipe by $by and a stop", 0, menus)
        assertEquals("The standard strip's size after a swipe by $by", 1f, scaleY)
        assertTrue("A swipe by $by scrolled the standard strip $way of its way", way > 0.5f)
    }

    private fun aDoubleTapZoomsTheStandardStripAlsoOutOfAFling() {
        val strip = standardStrip()
        swipe(middle, up)
        pass(120)
        repeat(2) {
            tap(middle)
            pass(100)
        }
        pass(SETTLES)
        assertEquals("The standard strip's size after a double tap out of a fling", 2f, strip.scaleY)
        assertEquals("Menus after a double tap out of a fling", 0, menus)
    }

    private fun aDoubleTapZoomsTheStandardStrip() {
        val strip = standardStrip()
        repeat(2) {
            tap(middle)
            pass(100)
        }
        pass(SETTLES)
        assertEquals("The standard strip's size after a double tap", 2f, strip.scaleY)

        val other = standardStrip()
        tap(middle)
        pass(100)
        swipe(middle, -up)
        pass(SETTLES)
        assertTrue("The standard strip's size after a double tap and drag is ${other.scaleY}", other.scaleY > 1.2f)
    }

    private fun standardStrip(): WebtoonRecyclerView {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java)
        activity.get().setTheme(R.style.Theme_Tachiyomi)
        activity.setup()
        val strip = WebtoonRecyclerView(activity.get())
        strip.layoutManager = LinearLayoutManager(activity.get())
        strip.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount() = 12
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
                object : RecyclerView.ViewHolder(View(parent.context)) {}.also {
                    it.itemView.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, HEIGHT)
                }
            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) = Unit
        }
        strip.scrollToPosition(5)
        strip.tapListener = { menus++ }
        menus = 0
        activity.get().setContentView(WebtoonFrame(activity.get()).apply { addView(strip) })
        view = activity.get().window.decorView
        pass(200)
        return strip
    }

    private fun strip(heights: List<Int> = List(12) { HEIGHT }, opensAt: Int = 5) = ImageViewerContinuousState().also {
        // As the app has it, unless zooming out is switched off
        it.minScale = 0.1f
        show(it, heights, opensAt)
    }

    private fun pages() = ImageViewerState().also { show(it) }

    private fun show(state: ImageViewerState, heights: List<Int> = List(12) { HEIGHT }, opensAt: Int = 5) {
        state.renderer.width = WIDTH
        state.renderer.height = HEIGHT
        val pages = heights.indices.map {
            object : ImagePage() {
                override val width = WIDTH
                override val height get() = heights[it]
            }
        }
        state.fetchPage = { pages.getOrNull(page + it) }
        state.onPageChange = { page += it }
        // The reader's menu and the page's
        state.onTap = { menus++ }
        state.onLongTap = { menus++ }
        page = opensAt
        menus = 0
        val activity = Robolectric.buildActivity(ComponentActivity::class.java)
        activity.get().setTheme(R.style.Theme_Tachiyomi)
        activity.setup()
        view = activity.get().window.decorView
        activity.get().setContent {
            state.scope = rememberCoroutineScope()
            if (state is ImageViewerContinuousState) {
                ImageViewerContinuous(
                    state = state,
                )
            } else {
                ImageViewer(state = state)
            }
        }
        pass(200)
    }

    private fun tap(at: Offset, lasts: Long = 40) {
        down(at)
        pass(lasts)
        lift(at)
    }

    private fun swipe(from: Offset, by: Offset) {
        down(from)
        drag(from, by)
        lift(from + by)
    }

    /** Up from the bottom edge, which the system takes for itself half way. */
    private fun goHome(by: Offset) {
        down(low)
        drag(low, by)
        send(MotionEvent.ACTION_CANCEL, low + by)
        pass(SETTLES)
    }

    /**
     * Two fingers, one over the other. They go [by] times as far from each other as they began, one after the other, and then
     * both by [pan], not quite as steadily, and one of them a little further.
     */
    private fun pinch(vararg by: Float, pan: Offset = Offset.Zero) {
        val second = 1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT
        var fingers = emptyList<Offset>()
        fun place(apart: Float, at: Offset = middle) {
            fingers = listOf(at - Offset(0f, SPREAD * apart / 2), at + Offset(0f, SPREAD * apart / 2))
        }
        fun move(to: (Float) -> Unit) = repeat(20) {
            pass(FRAME)
            to((it + 1) / 20f)
            send(MotionEvent.ACTION_MOVE, fingers)
        }
        place(1f)
        down(fingers[0])
        send(MotionEvent.ACTION_POINTER_DOWN or second, fingers)
        var apart = 1f
        for (next in by) {
            move { place(apart + (next - apart) * it) }
            apart = next
        }
        if (pan != Offset.Zero) move { place(apart * (1 + 0.01f * it), middle + pan * it) }
        send(MotionEvent.ACTION_POINTER_UP or second, fingers)
        // The one that is left still moves
        drag(fingers[0], pan * 0.2f)
        lift(fingers[0] + pan * 0.2f)
        pass(SETTLES)
    }

    private fun down(at: Offset) = send(MotionEvent.ACTION_DOWN, at)

    private fun drag(from: Offset, by: Offset, steps: Int = 8) = repeat(steps) {
        pass(FRAME)
        send(MotionEvent.ACTION_MOVE, from + by * ((it + 1f) / steps))
    }

    private fun lift(at: Offset) = send(MotionEvent.ACTION_UP, at)

    private fun send(action: Int, at: Offset) = send(action, listOf(at))

    private fun send(action: Int, at: List<Offset>) {
        val now = SystemClock.uptimeMillis()
        if (action == MotionEvent.ACTION_DOWN) downAt = now
        val fingers = Array(at.size) { MotionEvent.PointerProperties().apply { id = it } }
        val places = Array(at.size) {
            MotionEvent.PointerCoords().apply {
                x = at[it].x
                y = at[it].y
            }
        }
        val screen = InputDevice.SOURCE_TOUCHSCREEN
        val event = MotionEvent.obtain(downAt, now, action, at.size, fingers, places, 0, 0, 1f, 1f, 0, 0, screen, 0)
        val _ = view.dispatchTouchEvent(event)
        event.recycle()
        main.idle()
    }

    /** [time] of the phone's clock goes by, a frame at a time. */
    private fun pass(time: Long) {
        repeat((time / FRAME).toInt()) { main.idleFor(Duration.ofMillis(FRAME)) }
        main.idleFor(Duration.ofMillis(time % FRAME))
    }

    private companion object {
        const val WIDTH = 1078
        const val HEIGHT = 2399
        const val FRAME = 8L
        const val SETTLES = 2500L

        /** How far apart fingers begin a pinch. */
        const val SPREAD = 2000f

        /** In pages. */
        const val NEAR = 0.2f
    }
}
