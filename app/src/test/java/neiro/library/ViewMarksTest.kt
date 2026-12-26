package neiro.library

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.domain.manga.model.Manga

class ViewMarksTest {

    private fun series(id: Long, unread: Long, vararg categories: Long) =
        LibraryManga(
            manga = Manga.create().copy(id = id),
            categories = categories.toList(),
            totalChapters = unread,
            readCount = 0,
            bookmarkCount = 0,
            latestUpload = null,
            chapterFetchedAt = null,
            lastRead = null,
        )

    // 2 and 3 nested under 1
    private val parents = mapOf(2L to 1L, 3L to 1L)

    @Test
    fun `a view is paused when excluded, or left out while others are included`() {
        LibraryViewUpdate.paused(3, included = setOf(1, 2), excluded = setOf(3)) shouldBe true
        LibraryViewUpdate.paused(4, included = setOf(1, 2), excluded = emptySet()) shouldBe true
        LibraryViewUpdate.paused(4, included = emptySet(), excluded = emptySet()) shouldBe false
        LibraryViewUpdate.paused(1, included = setOf(1), excluded = emptySet()) shouldBe false
    }

    @Test
    fun `unread sums count each series once per view, a parent with its children`() {
        val library = listOf(
            series(10, unread = 5, 1),
            series(11, unread = 7, 2),
            // In a parent and its child: once in the parent's sum
            series(12, unread = 3, 1, 2),
            series(13, unread = 2),
            series(14, unread = 0, 4),
        )
        LibraryLooks.unread(library, parents) shouldBe mapOf(
            LibraryViews.ALL_ID to 17L,
            1L to 15L,
            2L to 10L,
            0L to 2L,
        )
    }

    @Test
    fun `update progress covers the views of the series still queued`() {
        val run = LibraryUpdateProgress.Run(
            queued = mapOf(10L to listOf(1L), 11L to listOf(2L), 12L to emptyList(), 13L to listOf(4L)),
            parents = parents,
        )
        run.progress() shouldBe mapOf(LibraryViews.ALL_ID to 0f, 1L to 0f, 2L to 0f, 0L to 0f, 4L to 0f)
        run.done(10L)
        run.done(13L) shouldBe mapOf(
            LibraryViews.ALL_ID to 0.5f,
            1L to 0.5f,
            2L to 0f,
            0L to 0f,
        )
        // Counted once; a series the update never queued changes nothing
        run.done(10L) shouldBe null
        run.done(99L) shouldBe null
        run.done(11L)
        run.done(12L) shouldBe emptyMap()
    }
}
