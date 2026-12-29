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
import java.io.IOException
import eu.kanade.tachiyomi.data.database.models.Track as DbTrack

/** One status and one score for trackers that each have their own. */
class ListChangesTest {

    private val statuses = HashMap<Long, Long>()
    private val scores = HashMap<Long, String>()

    /** What the entries were as they were sent. */
    private val sent = ArrayList<DbTrack>()

    /** How the entry stands on the lists, but on those of the trackers that are [silent] or where it is [gone]. */
    private val there = DbTrack.create(0)
    private val silent = HashSet<Long>()
    private val gone = HashSet<Long>()

    private fun tracker(id: Long, words: List<StringResource>, points: List<Double>) =
        mockk<BaseTracker> {
            every { getStatusList() } returns words.indices.map { it + 10L }
            every { getStatus(any()) } answers { words.getOrNull(firstArg<Long>().toInt() - 10) }
            // Kept in tenths, as some keep them in hundredths
            every { this@mockk.id } returns id
            every { name } returns "$id"
            coEvery { listed(any()) } answers {
                if (id in silent) throw IOException()
                there.takeIf { id !in gone }
            }
            every { getScoreList() } returns points.map { "$it" }
            every { indexToScore(any()) } answers { points[firstArg()] * 10 }
            every { get10PointScore(any()) } answers { firstArg<Track>().score / 10 }
            coEvery { setRemoteStatus(any(), any()) } answers {
                sent += firstArg<DbTrack>()
                statuses[id] = secondArg()
            }
            coEvery { setRemoteScore(any(), any()) } answers {
                sent += firstArg<DbTrack>()
                scores[id] = secondArg()
            }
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

    private fun link(tracker: Long) = Track(0, 1, tracker, 5, null, "", 50.0, 50, 10, 0.0, "", null, null, false)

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

    @Test
    fun `what was changed on the site since goes along`() = runBlocking<Unit> {
        there.last_chapter_read = 80.0
        there.status = 11
        there.started_reading_date = 5
        there.private = true
        there.library_id = 70
        changes.setScore(manga, 8) shouldBe emptyMap()
        sent.map { listOf(it.last_chapter_read, it.status, it.started_reading_date, it.private, it.library_id) }
            .toSet() shouldBe setOf(listOf(80.0, 11L, 5L, true, 70L))
        // The app thought it had 50
        sent.map { it.total_chapters }.toSet() shouldBe setOf(0L)
        there.total_chapters = 90
        changes.setStatus(manga, ListStatus.COMPLETED) shouldBe emptyMap()
        sent.last().total_chapters shouldBe 90
    }

    @Test
    fun `a list that can't be read, or hasn't got it, is left alone and named`() = runBlocking<Unit> {
        silent += 1
        gone += 2
        val left = mapOf(
            MR.strings.neiro_tracking_not_answered to listOf(1L),
            MR.strings.neiro_tracking_failed to listOf(2L),
        )
        changes.setScore(manga, 8) shouldBe left
        changes.setStatus(manga, ListStatus.READING) shouldBe left
        sent.size shouldBe 0
    }
}
