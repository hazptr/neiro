package neiro.live

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ContentAccess
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

class FirstFreeTest {

    private val now = Instant.fromEpochMilliseconds(1_800_000_000_000)

    private fun chapter(id: Long, access: ContentAccess = ContentAccess.Open, name: String = "Chapter $id") =
        Chapter.create().copy(id = id, name = name, contentAccess = access)

    private fun first(vararg chapters: Chapter) = firstFree(chapters.toList(), now)?.id

    @Test
    fun `skips chapters that are sold`() {
        first(
            chapter(1, ContentAccess.Locked),
            chapter(2, ContentAccess.Scheduled(now + 1.hours)),
            chapter(3, name = "\uD83D\uDD12 Chapter 3"),
            chapter(4, name = "\uD83D\uDCB4 (Volume) 4"),
            chapter(5),
        ) shouldBe 5
    }

    @Test
    fun `starts at a bought or by now free chapter`() {
        first(chapter(1, ContentAccess.Unlocked), chapter(2)) shouldBe 1
        first(chapter(1, ContentAccess.Unlocked, name = "\uD83D\uDD12 Chapter 1"), chapter(2)) shouldBe 1
        first(chapter(1, ContentAccess.Scheduled(now - 1.hours)), chapter(2)) shouldBe 1
    }

    @Test
    fun `starts at the first when all are sold`() {
        first(chapter(1, ContentAccess.Locked), chapter(2, ContentAccess.Locked)) shouldBe 1
        first() shouldBe null
    }
}
