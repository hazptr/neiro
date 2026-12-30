package neiro.downloads

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ContentAccess
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours

class LockedChaptersTest {

    private val now = Clock.System.now()
    private val open = chapter(ContentAccess.Open)
    private val bought = chapter(ContentAccess.Unlocked)
    private val locked = chapter(ContentAccess.Locked)
    private val later = chapter(ContentAccess.Scheduled(now + 1.hours))
    private val opened = chapter(ContentAccess.Scheduled(now - 1.hours))
    private val named = chapter(ContentAccess.Open, "\uD83D\uDD12 Chapter 5")

    @Test
    fun `only what can be read now is downloaded`() {
        LockedChapters.without(listOf(open, bought, locked, later, opened, named)) shouldBe listOf(open, bought, opened)
    }

    @Test
    fun `one asked for is kept from it only by its source`() {
        LockedChapters.without(listOf(named), asked = true) shouldBe listOf(named)
        LockedChapters.without(listOf(locked), asked = true) shouldBe emptyList()
        LockedChapters.without(listOf(later), asked = true) shouldBe emptyList()
    }

    private fun chapter(access: ContentAccess, name: String = "Chapter 1") =
        Chapter.create().copy(name = name, contentAccess = access)
}
