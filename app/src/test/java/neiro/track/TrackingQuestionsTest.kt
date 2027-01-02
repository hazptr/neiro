package neiro.track

import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.MangaTracker.AniList
import tachiyomi.domain.manga.model.MangaTracker.MyAnimeList
import tachiyomi.i18n.MR
import kotlin.time.Duration.Companion.seconds

/** What is asked after a login, in which order, and what is left behind when it isn't answered. */
class TrackingQuestionsTest {

    private val world = TrackingWorld(Dispatchers.Unconfined)
    private val said = world.said

    @BeforeEach
    fun setUp() = Dispatchers.setMain(Dispatchers.Unconfined)

    private val models = ArrayList<TrackingQuestionsModel>()

    @AfterEach
    fun tearDown() {
        // One that still counts would need the main thread later, and fail whichever test runs then
        runBlocking { models.forEach { it.viewModelScope.coroutineContext.job.cancelAndJoin() } }
        world.close()
        Dispatchers.resetMain()
    }

    private fun model() = TrackingQuestionsModel(world.auto, world.scan, said, world.logins).also { models += it }

    private fun TrackingQuestionsModel.library() = question.value as TrackingQuestion.Library

    private fun TrackingQuestionsModel.count() = runBlocking {
        withTimeout(5.seconds) { question.first { (it as TrackingQuestion.Library).found != null } }
        library().found?.count
    }

    @Test
    fun `MangaBaka comes first and decides what the library's number counts`() {
        world.has(world.manga(1, AniList to "1"), world.manga(2, MyAnimeList to "2"))
        val model = model()
        model.question.value shouldBe TrackingQuestion.MangaBaka
        model.answer(true).shouldBeFalse()
        model.count() shouldBe 2

        // Back, and the other answer
        model.back().shouldBeFalse()
        model.question.value shouldBe TrackingQuestion.MangaBaka
        model.answer(false).shouldBeFalse()
        model.count() shouldBe 1

        world.isScanWaiting.shouldBeFalse()
        model.answer(true).shouldBeTrue()
        world.isScanWaiting.shouldBeTrue()
        said.trackedOn() shouldBe setOf(2L)
        // The same tap again, while the page goes
        model.answer(false).shouldBeFalse()
        said.trackedOn() shouldBe setOf(2L)
    }

    @Test
    fun `more follow only while reading updates progress`() {
        said.setMangaBaka(true)
        val more = model().library()
        more.goesOn.shouldBeTrue()
        more.counted shouldBe MR.plurals.neiro_tracking_linked_more
        world.trackPreferences.autoUpdateTrack.set(false)
        val now = model().library()
        now.goesOn.shouldBeFalse()
        now.counted shouldBe MR.plurals.neiro_tracking_linked_count
    }

    @Test
    fun `only whole covers stand beside each other`() {
        fitting(372.dp, 72.dp, 8.dp) shouldBe 4
        fitting(392.dp, 72.dp, 8.dp) shouldBe 5
        fitting(391.dp, 72.dp, 8.dp) shouldBe 4
        fitting(760.dp, 96.dp, 8.dp) shouldBe 7
    }

    @Test
    fun `left midway the answers hold and the rest is a no`() {
        val model = model()
        model.answer(true).shouldBeFalse()
        model.back().shouldBeFalse()
        model.back().shouldBeTrue()
        said.matchesWithMangaBaka().shouldBeTrue()
        said.trackedOn() shouldBe emptySet()
        said.openNow().isAny.shouldBeFalse()
    }

    @Test
    fun `left at once both are a no`() {
        model().back().shouldBeTrue()
        said.matchesWithMangaBaka().shouldBeFalse()
        said.openNow().isAny.shouldBeFalse()
    }

    @Test
    fun `Ask first has him asked about each series, whatever the switch said`() {
        said.setMangaBaka(false)
        said.asksToTrack.set(false)
        model().back().shouldBeTrue()
        said.asksToTrack.get().shouldBeFalse()

        world.loggedIn.value = listOf(world.aniList, world.mal)
        model().answer(false).shouldBeTrue()
        said.asksToTrack.get().shouldBeTrue()
        said.askedAbout(isTrackedToo = false) shouldBe setOf(1L, 2L)
    }

    @Test
    fun `Track automatically asks again for the trackers it isn't tracked on`() {
        said.setMangaBaka(false)
        said.setLibrary(listOf(2), false)
        fun again() = TrackingQuestionsModel(world.auto, world.scan, said, world.logins, said.notTracked())
            .also { models += it }
        again().library().names shouldBe listOf("AniList")
        again().back().shouldBeTrue()
        said.trackedOn() shouldBe emptySet()
        again().answer(true).shouldBeTrue()
        said.trackedOn() shouldBe setOf(2L)
        again().question.value shouldBe null
    }

    @Test
    fun `closed with the app the rest is asked another time`() {
        model().answer(false).shouldBeFalse()
        // At once with the library, and its number still comes
        val again = model()
        again.library().names shouldBe listOf("AniList")
        again.count() shouldBe 0
    }

    @Test
    fun `a second tracker is only asked about itself`() {
        said.setMangaBaka(true)
        said.setLibrary(listOf(2), true)
        world.loggedIn.value = listOf(world.aniList, world.mal)
        val model = model()
        model.library().names shouldBe listOf("MyAnimeList")
        model.back().shouldBeTrue()
        said.trackedOn() shouldBe setOf(2L)
        said.openNow().isAny.shouldBeFalse()

        // Logged in again
        model().question.value shouldBe null
    }
}
