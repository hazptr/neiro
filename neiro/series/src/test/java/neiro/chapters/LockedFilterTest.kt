package neiro.chapters

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import neiro.uploads.ChapterListFilter
import neiro.uploads.ChapterUploads
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.TriState
import tachiyomi.core.common.preference.TriState.DISABLED
import tachiyomi.core.common.preference.TriState.ENABLED_IS
import tachiyomi.core.common.preference.TriState.ENABLED_NOT
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ContentAccess
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds

class LockedFilterTest {

    private val now = Clock.System.now()
    private val chapters = listOf(
        chapter(1, ContentAccess.Open),
        chapter(2, ContentAccess.Unlocked),
        chapter(3, ContentAccess.Scheduled(now - 1.hours)),
        chapter(4, ContentAccess.Locked),
        chapter(5, ContentAccess.Scheduled(now + 1.hours)),
        chapter(6, ContentAccess.Open, "\uD83D\uDD12 Chapter 6"),
    )

    private fun chapter(id: Long, access: ContentAccess, name: String = "Chapter $id") =
        Chapter.create().copy(id = id, url = "/$id", name = name, contentAccess = access)

    private fun shown(filter: TriState) =
        LockedFilter.apply(chapters.asSequence(), filter) { it }.map { it.id }.toList()

    private val listed =
        ChapterListFilter.Settings(emptySet(), ChapterUploads.Mode.ALL_UPLOADS, emptyList(), emptySet())

    @Test
    fun `only locked, without locked, off`() {
        shown(DISABLED) shouldBe listOf(1L, 2L, 3L, 4L, 5L, 6L)
        shown(ENABLED_IS) shouldBe listOf(4L, 5L, 6L)
        shown(ENABLED_NOT) shouldBe listOf(1L, 2L, 3L)
    }

    @Test
    fun `a chapter is listed once its time comes`() = runBlocking<Unit> {
        val opening = listOf(chapter(1, ContentAccess.Scheduled(Clock.System.now() + 300.milliseconds)))
        suspend fun states(filter: TriState) = LockedFilter.asChaptersOpen(
            flowOf(listed.copy(locked = filter)),
            settings = { it },
            chapters = { opening },
        ) { _, settings -> settings }
            .toList()
            .distinct()

        val states = states(ENABLED_NOT)
        states.map { it.openedAt } shouldBe
            listOf(null, (opening.single().contentAccess as ContentAccess.Scheduled).unlockAt)
        LockedFilter.apply(opening.asSequence(), ENABLED_NOT) { it }.toList() shouldBe opening
        states(DISABLED) shouldBe listOf(listed)
    }
}
