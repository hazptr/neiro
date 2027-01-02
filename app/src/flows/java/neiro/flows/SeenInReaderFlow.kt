package neiro.flows

import android.app.Application
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import android.widget.ScrollView
import androidx.activity.ComponentActivity
import androidx.compose.ui.platform.ComposeView
import neiro.uploads.Seen
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import java.time.Duration

/** A strip has the page between two chapters ready long before it is on the screen: only there it counts as seen. */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [37], application = Application::class)
class SeenInReaderFlow {
    @Test
    fun `seen while it is on the screen`() {
        val said = mutableListOf<Boolean>()
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        var isShown = true
        val page = ComposeView(activity).apply { setContent { Seen({ isShown }) { said += it } } }
        val strip = FrameLayout(activity).apply {
            addView(View(activity), FrameLayout.LayoutParams(1, FAR * 2))
            addView(page, FrameLayout.LayoutParams(100, 100).apply { topMargin = FAR })
        }
        val scroller = ScrollView(activity).apply { addView(strip) }
        activity.setContentView(scroller)
        val wait = { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1)) }
        wait()
        assertEquals("Ahead", emptyList<Boolean>(), said)
        scroller.scrollTo(0, FAR - 100)
        wait()
        assertEquals("At it", listOf(true), said)
        // The high quality reader leaves the view there while it draws the page elsewhere
        isShown = false
        wait()
        assertEquals("Drawn elsewhere", listOf(true, false), said)
        isShown = true
        wait()
        said.removeAt(0)
        said.removeAt(0)
        scroller.scrollTo(0, 0)
        wait()
        assertEquals("Back up", listOf(true, false), said)
        scroller.scrollTo(0, FAR - 100)
        wait()
        // As a strip puts it by
        strip.removeView(page)
        wait()
        assertEquals("Put by", listOf(true, false, true, false), said)
    }

    private companion object {
        const val FAR = 5_000
    }
}
