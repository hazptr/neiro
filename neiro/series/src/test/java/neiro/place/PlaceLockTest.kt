package neiro.place

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ContentAccess
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

class PlaceLockTest {

    private val now = Instant.fromEpochMilliseconds(1_800_000_000_000)

    private fun read(id: Long) = Chapter.create().copy(id = id, name = "$id", number = "$id", read = true)

    private fun open(id: Long) = read(id).copy(read = false)

    private fun locked(id: Long) = open(id).copy(contentAccess = ContentAccess.Locked)

    private fun opens(id: Long, days: Int) = open(id).copy(contentAccess = ContentAccess.Scheduled(now + days.days))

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
    fun `locked chapters further on aren't ahead`() {
        val place = place(read(1), open(2), open(3), locked(4), opens(5, days = 1))
        place.next?.id shouldBe 2
        place.ahead() shouldBe listOf(2L, 3L)
        place.lock shouldBe null
    }

    @Test
    fun `an open chapter behind locked ones is gone on with, as at the start`() {
        place(read(1), locked(2), locked(3), open(4), locked(5), open(6)).ahead() shouldBe listOf(4L, 6L)
        place(locked(1), open(2), locked(3), open(4)).let {
            it.goesOn?.id shouldBe 2
            it.ahead() shouldBe listOf(2L, 4L)
        }
    }

    @Test
    fun `what was left halfway behind the locked ones is where the user is`() {
        val halfway = open(6).copy(lastPageRead = 4)
        // Nothing that could be read was skipped for it, so it is no peek
        place(read(1), locked(2), locked(3), locked(4), open(5), halfway, at = 6).next?.id shouldBe 6
    }

    @Test
    fun `with all of them locked nothing is ahead`() {
        val place = place(locked(1), locked(2))
        place.first?.id shouldBe 1
        place.ahead() shouldBe emptyList()
    }

    @Test
    fun `an open upload is taken instead of the locked one`() {
        val copy = open(12).copy(number = "2")
        place(read(1), locked(2), copy, open(3)).ahead() shouldBe listOf(12L, 3L)
    }

    @Test
    fun `a locked chapter that was begun or is downloaded can be read`() {
        place(read(1), locked(2).copy(lastPageRead = 3), locked(3)).ahead() shouldBe listOf(2L)
        place(read(1), locked(2), locked(3), held = setOf(3)).ahead() shouldBe listOf(3L)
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
    fun `it opens when the first of the locked ones does, and is there from then on`() {
        val chapters = arrayOf(read(1), locked(2), opens(3, days = 9), opens(4, days = 2))
        place(*chapters).lock shouldBe Lock(opens = now + 2.days)
        place(*chapters, now = now + 2.days).ahead() shouldBe listOf(4L)
        // An update says it is open
        place(read(1), open(2), opens(3, days = 9)).ahead() shouldBe listOf(2L)
    }
}
