package neiro.library

import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import neiro.db.TestDatabase
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.data.manga.MangaMapper
import tachiyomi.data.subscribeToList

class NeiroLibraryQueryTest {

    private val test = TestDatabase()

    @AfterEach
    fun close() = test.close()

    private suspend fun chapter(id: Long, mangaId: Long, groups: String, read: Boolean) {
        test.chapter(id, mangaId)
        val _ = test.exec(
            """
            UPDATE chapter SET remote_scanlators = ?, user_read = ?, user_bookmark = ?, remote_date_upload = ?,
                state_date_fetch = ? WHERE id = ?
            """,
            groups,
            if (read) 1 else 0,
            id % 2,
            id * 10,
            id * 20,
            id,
        )
        if (!read) return
        val _ = test.exec(
            "INSERT INTO history(manga_id, chapter_id, read_at, read_duration) VALUES (?, ?, ?, 0)",
            mangaId,
            id,
            id * 30,
        )
    }

    @Test
    fun `the library reads what Mihon's view has, also with excluded scanlators`() = runBlocking<Unit> {
        listOf(1L, 2L, 3L, 4L).forEach { test.manga(it, favorite = it != 4L) }
        val _ = test.exec("UPDATE manga SET remote_memo = x'7b7d'")
        test.category(1)
        val _ = test.exec("INSERT INTO manga_category(manga_id, category_id) VALUES (1, 1)")
        for (manga in listOf(1L, 2L, 4L)) {
            chapter(manga * 10, manga, "[]", read = true)
            chapter(manga * 10 + 1, manga, """["A"]""", read = false)
            chapter(manga * 10 + 2, manga, """["A","B"]""", read = false)
            chapter(manga * 10 + 3, manga, """["B"]""", read = true)
        }
        val _ = test.exec("INSERT INTO excluded_scanlator(manga_id, scanlator) VALUES (1, 'B'), (1, '')")

        val mihon = test.database.libraryViewQueries.library(MangaMapper::mapLibraryManga).subscribeToList().first()
        val neiro = test.database.neiroLibraryQueries.library(MangaMapper::mapLibraryManga).subscribeToList().first()
        neiro shouldContainExactlyInAnyOrder mihon
        neiro.associate { it.id to it.totalChapters } shouldBe mapOf(1L to 2L, 2L to 4L, 3L to 0L)
    }
}
