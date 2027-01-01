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
        val strip = strip()
        val before = strip.documentY
        tap(low)
        pass(120)
        goHome(up)
        assertEquals("The size after a tap and the way home", 1f, strip.scale)
        assertEquals("The place after a tap and the way home", before, strip.documentY, 1f)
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
        for (viewer in listOf(::strip, ::pages)) {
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

    private fun strip() = ImageViewerContinuousState().also {
        // As the app has it, unless zooming out is switched off
        it.minScale = 0.1f
        show(it)
    }

    private fun pages() = ImageViewerState().also(::show)

    private fun show(state: ImageViewerState) {
        state.renderer.width = WIDTH
        state.renderer.height = HEIGHT
        val pages = List(12) {
            object : ImagePage() {
                override val width = WIDTH
                override val height = HEIGHT
            }
        }
        state.fetchPage = { pages.getOrNull(page + it) }
        state.onPageChange = { page += it }
        // The reader's menu and the page's
        state.onTap = { menus++ }
        state.onLongTap = { menus++ }
        page = 5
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

    private fun down(at: Offset) = send(MotionEvent.ACTION_DOWN, at)

    private fun drag(from: Offset, by: Offset, steps: Int = 8) = repeat(steps) {
        pass(FRAME)
        send(MotionEvent.ACTION_MOVE, from + by * ((it + 1f) / steps))
    }

    private fun lift(at: Offset) = send(MotionEvent.ACTION_UP, at)

    private fun send(action: Int, at: Offset) {
        val now = SystemClock.uptimeMillis()
        if (action == MotionEvent.ACTION_DOWN) downAt = now
        val event = MotionEvent.obtain(downAt, now, action, at.x, at.y, 0)
        event.source = InputDevice.SOURCE_TOUCHSCREEN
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
    }
}
