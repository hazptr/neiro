package neiro.track

import dev.icerock.moko.resources.StringResource
import eu.kanade.domain.track.model.toDbTrack
import eu.kanade.tachiyomi.data.track.BaseTracker
import eu.kanade.tachiyomi.network.HttpException
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.serialization.SerializationException
import mihon.core.common.MangaOrdinal
import neiro.network.Refused
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.track.model.Track
import tachiyomi.domain.track.model.TrackDate
import tachiyomi.i18n.MR
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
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
    private val loggedOut = HashSet<Long>()
    private val refusing = HashMap<Long, Exception>()

    /** How many chapters are read here. */
    private var here = 0

    private fun tracker(id: Long, words: List<StringResource>, points: List<Double>) = mockk<BaseTracker> {
        every { getStatusList() } returns words.indices.map { it + 10L }
        every { getStatus(any()) } answers { words.getOrNull(firstArg<Long>().toInt() - 10) }
        // Kept in tenths, as some keep them in hundredths
        every { this@mockk.id } returns id
        every { name } returns "$id"
        every { isLoggedIn } answers { id !in loggedOut }
        coEvery { listed(any()) } answers {
            if (id in silent) throw IOException(UnknownHostException())
            there.takeIf { id !in gone }
        }
        every { getScoreList() } returns points.map { "$it" }
        every { indexToScore(any()) } answers { points[firstArg()] * 10 }
        every { get10PointScore(any()) } answers { firstArg<Track>().score / 10 }
        coEvery { setRemoteStatus(any(), any()) } answers {
            refusing[id]?.let { throw it }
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
        mockk {
            coEvery { await(any(), any()) } answers {
                (1..here).map { Chapter.create().copy(number = MangaOrdinal.parse("$it"), read = true) }
            }
        },
    )

    private fun link(tracker: Long) =
        Track(0, 1, tracker, 5, null, "", 0.0, 50.0, 0, 50, 10, 0.0, "", null, null, false)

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
        val startDate = TrackDate.Day(LocalDate(2026, 12, 5))
        there.last_chapter_read = 80.0
        there.status = 11
        there.started_reading_date = startDate
        there.private = true
        there.library_id = 70
        changes.setScore(manga, 8) shouldBe emptyMap()
        sent.map { listOf(it.last_chapter_read, it.status, it.started_reading_date, it.private, it.library_id) }
            .toSet() shouldBe setOf(listOf(80.0, 11L, startDate, true, 70L))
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
            MR.strings.exception_unknown_host to listOf(1L),
            MR.strings.neiro_tracking_failed to listOf(2L),
        )
        changes.setScore(manga, 8) shouldBe left
        changes.setStatus(manga, ListStatus.READING) shouldBe left
        sent.size shouldBe 0
    }

    @Test
    fun `a status that keeps the place brings a list that is behind to what is read here`() = runBlocking<Unit> {
        fun sentWith(status: ListStatus, listed: Int, total: Int = 0): List<Double> = runBlocking {
            sent.clear()
            there.last_chapter_read = listed.toDouble()
            there.total_chapters = total.toLong()
            changes.setStatus(manga, status) shouldBe emptyMap()
            sent.map { it.last_chapter_read }
        }
        here = 24
        sentWith(ListStatus.READING, listed = 0) shouldBe listOf(24.0, 24.0)
        sentWith(ListStatus.COMPLETED, listed = 0) shouldBe listOf(24.0)
        // Further than here
        sentWith(ListStatus.READING, listed = 80) shouldBe listOf(80.0, 80.0)
        // These clear it, or count from the start
        sentWith(ListStatus.PLAN_TO_READ, listed = 0) shouldBe listOf(0.0)
        sentWith(ListStatus.REREADING, listed = 3) shouldBe listOf(3.0)
        // It wouldn't take more
        sentWith(ListStatus.READING, listed = 0, total = 20) shouldBe listOf(20.0, 20.0)
        sentWith(ListStatus.READING, listed = 22, total = 20) shouldBe listOf(22.0, 22.0)
    }

    @Test
    fun `a status set on one tracker does the same`() = runBlocking<Unit> {
        here = 24
        suspend fun place(status: Long): Double {
            val entry = asListed(full, link(1)).toDbTrack()
            changes.catchUp(full, 1, entry, ListStatus.of(full.getStatus(status)))
            return entry.last_chapter_read
        }
        place(10) shouldBe 24.0
        // One only it has
        place(99) shouldBe 0.0
        there.last_chapter_read = 80.0
        place(10) shouldBe 80.0
        place(99) shouldBe 80.0
        // Not known, so as the app has it
        silent += 1
        place(10) shouldBe 50.0
    }

    @Test
    fun `a status set on a server of one's own marks nothing read there`() = runBlocking<Unit> {
        here = 24
        val komga = tracker(6, listOf(MR.strings.reading), listOf(0.0))
        val entry = link(6).toDbTrack().apply { last_chapter_read = 3.0 }
        changes.catchUp(komga, 1, entry, ListStatus.READING)
        entry.last_chapter_read shouldBe 3.0
    }

    @Test
    fun `one thing changed goes out with the rest as the list has it`() = runBlocking<Unit> {
        val since = TrackDate.Day(LocalDate(2019, 1, 1))
        there.started_reading_date = since
        there.last_chapter_read = 80.0
        val sent = asListed(full, link(1))
        sent.startDate shouldBe since
        sent.lastReadChapter shouldBe 80.0
        // Not known, so as the app has it
        silent += 1
        asListed(full, link(1)) shouldBe link(1)
    }

    @Test
    fun `a tracker that refuses is named with what it said`() = runBlocking<Unit> {
        val said = ArrayList<Pair<Long, String>>()
        suspend fun set(e: Exception): Map<StringResource, List<Long>> {
            refusing[1] = e
            return changes.setStatus(manga, ListStatus.READING) { id, words -> said += id to words }
        }
        set(Refused("Still releasing")) shouldBe emptyMap()
        said shouldBe listOf(1L to "Still releasing")
        set(Refused(null)) shouldBe mapOf(MR.strings.neiro_tracking_not_changed to listOf(1L))
        // It answered, but not with anything of use
        listOf(HttpException(500), IOException("No data"), SerializationException()).forEach {
            set(it) shouldBe mapOf(MR.strings.neiro_tracking_not_changed to listOf(1L))
        }
        set(IOException(SocketTimeoutException())) shouldBe mapOf(MR.strings.exception_unknown_host to listOf(1L))
        loggedOut += 1
        set(IOException()) shouldBe mapOf(MR.strings.login_title to listOf(1L))
        said.size shouldBe 1
        // The other got it each time
        sent.size shouldBe 7
    }
}
