package neiro.library

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.domain.manga.model.Manga
import kotlin.time.Instant

class LibraryMosaicsTest {

    private fun series(id: Long, lastRead: Long?, vararg categories: Long) = LibraryManga(
        manga = Manga.create().copy(id = id),
        categories = categories.toList(),
        totalChapters = 0,
        readCount = 0,
        bookmarkCount = 0,
        latestUpload = null,
        chapterFetchedAt = null,
        lastRead = lastRead?.let { Instant.fromEpochMilliseconds(it) },
    )

    @Test
    fun `views show their series read last, a parent its children's too, each once`() {
        val library = listOf(
            series(1, lastRead = 10, 1),
            series(2, lastRead = 50, 2),
            series(3, lastRead = null),
            series(4, lastRead = 30, 1, 2),
            series(5, lastRead = 20, 1),
            series(6, lastRead = 40, 1),
        )
        // 2 is nested under 1
        val mosaics = LibraryMosaics.mosaics(library, mapOf(2L to 1L))
        mosaics.mapValues { (_, covers) -> covers.map { it.mangaId } } shouldBe mapOf(
            LibraryViews.ALL_ID to listOf(2L, 6L, 4L, 5L),
            1L to listOf(2L, 6L, 4L, 5L),
            2L to listOf(2L, 4L),
            0L to listOf(3L),
        )
    }
}
