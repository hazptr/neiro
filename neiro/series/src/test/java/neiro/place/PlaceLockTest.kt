package neiro.place

import io.kotest.matchers.shouldBe
import mihon.core.common.MangaOrdinal
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ContentAccess
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

class PlaceLockTest {

    private val now = Instant.fromEpochMilliseconds(1_800_000_000_000)

    private fun read(id: Long) = Chapter.create().copy(id = id, name = "$id", number = MangaOrdinal("$id"), read = true)

    private fun open(id: Long) = read(id).copy(read = false)

    private fun locked(id: Long) = open(id).copy(contentAccess = ContentAccess.Locked)

    private fun opens(id: Long, days: Int) = open(id).copy(contentAccess = ContentAccess.Scheduled(now + days.days))

    /** Another group's upload of the chapter [number]. */
    private fun Chapter.copyOf(number: Int) =
        copy(name = "$number", number = MangaOrdinal("$number"), scanlators = listOf("Larkspur"))

    private fun place(
        vararg chapters: Chapter,
        at: Long? = chapters.lastOrNull { it.read }?.id,
        held: Set<Long> = emptySet(),
        now: Instant = this.now,
    ): Place {
        val marks = listOfNotNull(at?.let { ReadMark(it, at = 1, duration = 60_000, moved = true) })
        return Place.of(chapters.toList(), chapters.toList(), marks, now, held)
    }

    private fun Place.ahead() = ahead.map { it.id }

    @Test
    fun `read up to the lock there is nothing to go on with, and it is up to date`() {
        val place = place(read(1), read(2), locked(3), open(4).copy(name = "\uD83D\uDD12 4"))
        place.next shouldBe null
        place.ahead() shouldBe emptyList()
        place.lock shouldBe Lock(opens = null)
        SeriesStand.of(place, complete = true).kind shouldBe SeriesStand.Kind.UP_TO_DATE
        // Read to its real end it has no lock
        place(read(1), read(2)).lock shouldBe null
    }

    @Test
    fun `what is ahead ends at a locked chapter`() {
        val place = place(read(1), open(2), open(3), locked(4), open(5))
        place.next?.id shouldBe 2
        place.ahead() shouldBe listOf(2L, 3L)
        place.lock shouldBe null
        place(locked(1), open(2), locked(3), open(4)).ahead() shouldBe listOf(2L)
    }

    @Test
    fun `behind a locked chapter nothing is gone on with, however much is open`() {
        val place = place(read(1), opens(2, days = 3), open(3), open(4))
        place.next shouldBe null
        place.ahead() shouldBe emptyList()
        place.lock shouldBe Lock(opens = now + 3.days)
        place.isReadToEnd shouldBe false
    }

    @Test
    fun `a page turned in the newest free chapters doesn't lose what is locked before them`() {
        fun chapters(between: (Long) -> Chapter) = (1L..250L).map {
            when (it) {
                in 1L..3L -> read(it)
                in 4L..247L -> between(it)
                else -> open(it)
            }
        }
        val marks = listOf(
            ReadMark(248, at = 2, duration = 60_000, moved = true),
            ReadMark(3, at = 1, duration = 60_000, moved = true),
        )
        fun place(chapters: List<Chapter>) = Place.of(chapters, chapters, marks, now, held = setOf(248))

        val locked = place(chapters(::locked))
        locked.anchor?.id shouldBe 3
        locked.next shouldBe null
        SeriesStand.of(locked, complete = true).kind shouldBe SeriesStand.Kind.UP_TO_DATE

        val unlocked = place(chapters(::open))
        unlocked.next?.id shouldBe 4
        unlocked.ahead.size shouldBe 247
        SeriesStand.of(unlocked, complete = true).kind shouldBe SeriesStand.Kind.MIDDLE
    }

    @Test
    fun `with all of them locked nothing is ahead`() {
        val place = place(locked(1), locked(2))
        place.first?.id shouldBe 1
        place.ahead() shouldBe emptyList()
    }

    @Test
    fun `an open upload is taken instead of the locked one`() {
        val copy = open(12).copyOf(2)
        place(read(1), locked(2), copy, open(3)).ahead() shouldBe listOf(12L, 3L)
    }

    @Test
    fun `a locked chapter that was begun or is downloaded can be read`() {
        place(read(1), locked(2).copy(lastPageRead = 3), locked(3)).ahead() shouldBe listOf(2L)
        place(read(1), locked(2), locked(3), held = setOf(2)).ahead() shouldBe listOf(2L)
        place(locked(1), open(2), held = setOf(1)).first?.id shouldBe 1
    }

    @Test
    fun `a read chapter that is sold still says where the user is`() {
        val sold = read(2).copy(contentAccess = ContentAccess.Locked)
        place(open(1), sold, open(3)).let {
            it.anchor?.id shouldBe 2
            it.next?.id shouldBe 3
        }
    }

    @Test
    fun `it opens with the first upload of the next chapter, and is there from then on`() {
        val chapters = arrayOf(read(1), opens(2, days = 9), opens(12, days = 5).copyOf(2), opens(3, days = 2))
        place(*chapters).lock shouldBe Lock(opens = now + 5.days)
        place(*chapters, now = now + 5.days).ahead() shouldBe listOf(12L, 3L)
        // An update says it is open
        place(read(1), open(2), opens(3, days = 9)).ahead() shouldBe listOf(2L)
    }
}
