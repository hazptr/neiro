package neiro.story

import android.view.View
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsContext
import androidx.navigation3.runtime.NavKey
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import mihon.core.navigation.MangaRoute
import mihon.core.navigation.Navigator
import neiro.look.MaterialOpening
import neiro.look.OpeningPart
import neiro.look.cut.CutOpening
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test

class SeriesOpeningTest {

    private data object Shelf : NavKey
    private data object Settings : NavKey

    private val first = MangaRoute(1)
    private val second = MangaRoute(2)

    /** Milliseconds between two frames. */
    private var frame = 16L

    @AfterEach
    fun reset() {
        SeriesOpening.screens.clear()
        SeriesOpening.forget(window)
        listOf(first, second).forEach { route -> SeriesOpening.headerOf(route.mangaId)?.let(SeriesOpening::leavePage) }
    }

    private val window = mockk<View>()

    private fun setting(part: OpeningPart, isStill: Boolean, isBeside: Boolean) = OpeningSetting(
        part = part,
        isStill = isStill,
        landing = Rect.Zero,
        landingBeside = Rect.Zero,
        bannerFoot = 0f,
        hasColumns = false,
        color = Color.Black,
        isBeside = { isBeside },
        hasBanner = { true },
        view = window,
        models = mockk(),
    )

    private fun opening(
        part: OpeningPart = CutOpening,
        isStill: Boolean = false,
        isBeside: Boolean = false,
        test: suspend TestScope.() -> Unit,
    ) = runTest {
        val clock = object : MonotonicFrameClock {
            override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
                delay(frame)
                return onFrame(currentTime * 1_000_000)
            }
        }
        val job = Job()
        SeriesOpening.setting = setting(part, isStill, isBeside)
        SeriesOpening.scope = CoroutineScope(coroutineContext + clock + job)
        shows(Shelf)
        go(Shelf)
        test()
        job.cancel()
    }

    /** Its screen is there, and a series' page is built unless it still [waits]. */
    private fun shows(route: NavKey, waits: Boolean = false) {
        if (route is MangaRoute && !waits) page(route).frame = Rect(0f, 0f, 1f, 1f)
        SeriesOpening.screens += mockk<OpeningScreen> {
            every { picture } returns ScreenPicture()
            every { isDrawn } returns true
            every { isLeaving } returns false
            every { shows(any()) } answers { firstArg<NavKey>() == route }
        }
    }

    private fun go(vararg routes: NavKey) = SeriesOpening.follow(routes.toList(), null)

    private fun TestScope.wait(millis: Long) = advanceTimeBy(millis)

    private val pictures = mockk<GraphicsContext>(relaxed = true)

    private fun leaves(route: NavKey, isTaken: Boolean = false) {
        val screen = SeriesOpening.screens.first { it.shows(route) }
        SeriesOpening.screens -= screen
        screen.picture.isTaken = isTaken
        SeriesOpening.left(screen, mockk(), pictures)
    }

    @Test
    fun `a window that is gone isn't kept, and one opened since stays`() = opening {
        SeriesOpening.isIn(window) shouldBe true
        SeriesOpening.forget(mockk())
        SeriesOpening.isIn(window) shouldBe true
        SeriesOpening.forget(window)
        SeriesOpening.isIn(window) shouldBe false
    }

    @Test
    fun `a list gone too early goes on as its picture`() = opening {
        go(Shelf, first)
        shows(first)
        wait(100)
        leaves(Shelf, isTaken = true)
        val move = SeriesOpening.move.shouldNotBeNull()
        SeriesOpening.gone(move).shouldNotBeNull().isPage shouldBe false
        verify(exactly = 0) { pictures.releaseGraphicsLayer(any()) }
        wait(300)
        SeriesOpening.move shouldBe null
        verify(exactly = 1) { pictures.releaseGraphicsLayer(any()) }
    }

    @Test
    fun `a series opens in 170 ms and is over once the list is gone`() = opening {
        go(Shelf, first)
        SeriesOpening.p shouldBe 0f
        shows(first)
        wait(200)
        SeriesOpening.p shouldBe 1f
        SeriesOpening.move.shouldNotBeNull().isMoving shouldBe false
        leaves(Shelf)
        SeriesOpening.move.shouldBeNull()
    }

    @Test
    fun `it stays closed until its page is drawn`() = opening {
        go(Shelf, first)
        wait(200)
        SeriesOpening.p shouldBe 0f
        shows(first)
        wait(100)
        (SeriesOpening.p > 0.5f) shouldBe true
    }

    @Test
    fun `it waits for what its page is built of, but not for long`() = opening {
        go(Shelf, first)
        shows(first, waits = true)
        wait(400)
        SeriesOpening.p shouldBe 0f
        wait(400)
        SeriesOpening.p shouldBe 1f
    }

    @Test
    fun `slow frames delay it, they skip nothing`() = opening {
        frame = 100
        go(Shelf, first)
        shows(first)
        wait(450)
        (SeriesOpening.p < 1f) shouldBe true
        wait(1000)
        SeriesOpening.p shouldBe 1f
    }

    @Test
    fun `going back on the way turns around from there`() = opening {
        go(Shelf, first)
        shows(first)
        wait(100)
        val before = SeriesOpening.p
        (before > 0f) shouldBe true
        val move = SeriesOpening.move
        go(Shelf)
        SeriesOpening.move shouldBe move
        SeriesOpening.p shouldBe before
        move.shouldNotBeNull().isLeaving shouldBe true
        wait(260)
        SeriesOpening.p shouldBe 0f
    }

    @Test
    fun `the app's own motion back stays out while a series opens`() = opening {
        val navigator = mockk<Navigator>(relaxed = true)
        opensByGesture(navigator) shouldBe false
        go(Shelf, first)
        opensByGesture(navigator) shouldBe true
    }

    @Test
    fun `another series while one closes opens from the start`() = opening {
        go(Shelf, first)
        shows(first)
        wait(400)
        go(Shelf)
        wait(50)
        go(Shelf, second)
        SeriesOpening.p shouldBe 0f
        SeriesOpening.move.shouldNotBeNull().page shouldBe second
    }

    @Test
    fun `a page that is gone before it is closed leaves the list whole`() = opening {
        go(Shelf, first)
        shows(first)
        wait(400)
        leaves(Shelf)
        shows(Shelf)
        go(Shelf)
        wait(50)
        leaves(first)
        SeriesOpening.move.shouldBeNull()
    }

    @Test
    fun `only pages of series take part`() = opening {
        go(Shelf, Settings)
        SeriesOpening.move.shouldBeNull()
        go(Shelf, first)
        SeriesOpening.move.shouldBeNull()
        go(Shelf, first, Settings)
        go(Shelf, first)
        SeriesOpening.move.shouldBeNull()
    }

    @Test
    fun `Material leaves one without a cover to the app`() = opening(MaterialOpening(Color.Black)) {
        go(Shelf, first)
        SeriesOpening.move.shouldBeNull()
        go(Shelf)
        SeriesOpening.move.shouldBeNull()
    }

    @Test
    fun `beside the list only the first one opens`() = opening(isBeside = true) {
        go(Shelf, first)
        shows(first)
        wait(400)
        SeriesOpening.move.shouldBeNull()
        go(Shelf, first, second)
        SeriesOpening.move.shouldBeNull()
    }

    @Test
    fun `without animations it is there at once`() = opening(isStill = true) {
        go(Shelf, first)
        wait(1)
        SeriesOpening.p shouldBe 1f
    }

    @Test
    fun `a page the app starts with doesn't open`() = opening {
        SeriesOpening.screens.clear()
        go(Shelf, first)
        SeriesOpening.p shouldBe 1f
        SeriesOpening.move.shouldNotBeNull().isMoving shouldBe false
    }

    private fun page(route: MangaRoute) =
        SeriesOpening.view(route.mangaId, foldOpen = true).also { SeriesOpening.page(route.mangaId, it) }

    @Test
    fun `a page known on its way is there at once`() = opening {
        go(Shelf, first)
        shows(first)
        wait(100)
        page(first).arrival.isIn shouldBe true
    }

    @Test
    fun `one waited for in its place comes in over its bars`() = opening {
        go(Shelf, first)
        shows(first, waits = true)
        wait(800)
        page(first).arrival.isIn shouldBe false
    }

    @Test
    fun `a page that doesn't move is whole from the start`() = opening(MaterialOpening(Color.Black)) {
        go(Shelf, first)
        page(first).arrival.isIn shouldBe true
    }

    @Test
    fun `the clock goes by the banner of a page that didn't move, asked for before it was there`() =
        opening(MaterialOpening(Color.Black)) {
            listOf(first, second).forEach { route ->
                SeriesOpening.follow(listOf(Shelf, route), front = route.mangaId)
                SeriesOpening.isClockOnBanner shouldBe false
                // As between two frames
                Snapshot.sendApplyNotifications()
                page(route).isClockOnBanner = true
                SeriesOpening.isClockOnBanner shouldBe true
                Snapshot.sendApplyNotifications()
            }
        }
}
