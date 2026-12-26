package neiro.library

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.Manga
import kotlin.time.Clock

class HiddenSeriesTest {

    @AfterEach
    fun tearDown() = HiddenSeries.reset()

    private val favorite = Manga.create().copy(id = 1, favoriteAt = Clock.System.now())

    @Test
    fun `until the locks are read every series counts as hidden`() = runTest {
        HiddenSeries.reset()
        HiddenSeries.isHidden(1) shouldBe true
        HiddenSeries.isLocked(1) shouldBe true
        HiddenSeries.notifiable(listOf(1L, 2L)) { it } shouldBe emptyList()
        HiddenSeries.counted(1, 3) shouldBe 0
        // The waiting checks give up closed (virtual time: the wait passes at once)
        HiddenSeries.awaitIsHidden(1) shouldBe true
        HiddenSeries.awaitVisible(listOf(1L, 2L)) { it } shouldBe emptyList()
        HiddenSeries.awaitNotifiable(listOf(1L, 2L)) { it } shouldBe emptyList()
    }

    @Test
    fun `once read only the hidden series are`() = runTest {
        HiddenSeries.publish(hidden = setOf(1), locked = setOf(1, 2), hiddenKeys = setOf(SeriesKey(7, "/a")))
        HiddenSeries.isHidden(1) shouldBe true
        HiddenSeries.isHidden(2) shouldBe false
        HiddenSeries.awaitVisible(listOf(1L, 2L, 3L)) { it } shouldBe listOf(2L, 3L)
        // What outlives the session leaves out every locked view's series, unlocked or not
        HiddenSeries.notifiable(listOf(1L, 2L, 3L)) { it } shouldBe listOf(3L)
        HiddenSeries.counted(2, 3) shouldBe 0
        HiddenSeries.counted(3, 3) shouldBe 3
        HiddenSeries.sourceCounts(flowOf(listOf("a" to 3L, "b" to 1L))) { if (it == "a") 8L else 7L }
            .first() shouldBe listOf("a" to 3L)
    }

    @Test
    fun `a source's titles leave out the hidden series by source and url`() = runTest {
        val hidden = SeriesKey(source = 7, url = "/a")
        HiddenSeries.publish(hidden = setOf(1), locked = setOf(1), hiddenKeys = setOf(hidden))
        val titles = listOf(hidden, SeriesKey(source = 8, url = "/a"), SeriesKey(source = 7, url = "/b"))
        val keys = HiddenSeries.hiddenKeys.first()
        HiddenSeries.listed(titles, keys) { it } shouldBe titles.drop(1)
        HiddenSeries.listed(titles, emptySet()) { it } shouldBe titles
    }

    @Test
    fun `a flow waits for the locks`() = runTest {
        val items = HiddenSeries.manga(flowOf(listOf(favorite, favorite.copy(id = 2))))
        HiddenSeries.publish(hidden = setOf(1), locked = setOf(1))
        items.first().map { it.id } shouldBe listOf(2L)
    }
}
