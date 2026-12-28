package neiro.track

import dev.icerock.moko.resources.StringResource
import eu.kanade.tachiyomi.data.track.BaseTracker
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.track.model.Track
import tachiyomi.i18n.MR

/** One status and one score for trackers that each have their own. */
class ListChangesTest {

    private val statuses = HashMap<Long, Long>()
    private val scores = HashMap<Long, String>()

    private fun tracker(id: Long, words: List<StringResource>, points: List<Double>) =
        mockk<BaseTracker> {
            every { getStatusList() } returns words.indices.map { it + 10L }
            every { getStatus(any()) } answers { words.getOrNull(firstArg<Long>().toInt() - 10) }
            // Kept in tenths, as some keep them in hundredths
            every { getScoreList() } returns points.map { "$it" }
            every { indexToScore(any()) } answers { points[firstArg()] * 10 }
            every { get10PointScore(any()) } answers { firstArg<Track>().score / 10 }
            coEvery { setRemoteStatus(any(), any()) } answers { statuses[id] = secondArg() }
            coEvery { setRemoteScore(any(), any()) } answers { scores[id] = secondArg() }
        }

    private val full = tracker(
        1,
        listOf(MR.strings.reading, MR.strings.completed, MR.strings.repeating),
        listOf(0.0) + (1..10).map { it.toDouble() },
    )
    private val lists = tracker(2, listOf(MR.strings.wish_list, MR.strings.reading_list), listOf(0.0, 3.3, 6.6, 10.0))

    private val changes = ListChanges(
        mockk {
            coEvery { links(any()) } returns listOf(1L, 2L, 3L).map { link(it) }
            every { loggedIn(any()) } answers {
                when (firstArg<Long>()) {
                    1L -> full
                    2L -> lists
                    else -> null
                }
            }
        },
    )

    private fun link(tracker: Long) = Track(0, 1, tracker, 5, null, "", 0.0, 0, 10, 0.0, "", null, null, false)

    private val manga = Manga.create()

    @Test
    fun `there is what any of the trackers has, and it is set on those that have it`() = runBlocking<Unit> {
        changes.statuses(manga) shouldBe
            listOf(ListStatus.READING, ListStatus.COMPLETED, ListStatus.PLAN_TO_READ, ListStatus.REREADING)
        changes.setStatus(manga, ListStatus.READING)
        statuses shouldBe mapOf(1L to 10L, 2L to 11L)
        statuses.clear()
        changes.setStatus(manga, ListStatus.REREADING)
        statuses shouldBe mapOf(1L to 12L)
        ListStatus.of(MR.strings.unfinished_list) shouldBe ListStatus.DROPPED
        ListStatus.of(null) shouldBe null
    }

    @Test
    fun `a score is the nearest each has, and only none takes it away`() = runBlocking<Unit> {
        fun set(score: Int) = runBlocking {
            changes.setScore(manga, score)
            scores.toMap()
        }
        set(8) shouldBe mapOf(1L to "8.0", 2L to "6.6")
        set(1) shouldBe mapOf(1L to "1.0", 2L to "3.3")
        set(0) shouldBe mapOf(1L to "0.0", 2L to "0.0")
    }
}
