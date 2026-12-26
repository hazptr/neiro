package neiro.history

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import neiro.db.TestDatabase
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test

class CountReadTest {

    private val t = TestDatabase()

    @AfterEach
    fun close() = t.close()

    private suspend fun chapter(id: Long, series: Long, group: String, read: Boolean) {
        t.chapter(id, series)
        t.exec(
            "UPDATE chapter SET remote_scanlators = ?, user_read = ? WHERE id = ?",
            """["$group"]""",
            if (read) 1 else 0,
            id,
        )
    }

    private suspend fun readAt(chapter: Long, series: Long, at: Long?) =
        t.exec(
            "INSERT INTO history(manga_id, chapter_id, read_at, read_duration) VALUES (?, ?, ?, 0)",
            series,
            chapter,
            at,
        )

    @Test
    fun `counts the series read, in the library or not, without a blocked group's chapters`(): Unit = runBlocking {
        t.manga(1, favorite = true)
        t.manga(2)
        t.manga(3, favorite = true)
        t.manga(4)
        chapter(11, 1, "Lantern", read = true)
        chapter(12, 1, "Blocked", read = false)
        chapter(21, 2, "Lantern", read = true)
        chapter(22, 2, "Lantern", read = false)
        // Never read, and removed from history
        chapter(31, 3, "Lantern", read = false)
        chapter(41, 4, "Lantern", read = true)
        readAt(11, 1, 5)
        readAt(21, 2, 6)
        readAt(41, 4, null)
        t.exec("INSERT INTO excluded_scanlator(manga_id, scanlator) VALUES (1, 'Blocked')")

        countRead(t.database).first().associate { it.id to it.unreadCount } shouldBe mapOf(1L to 0L, 2L to 1L)
    }
}
