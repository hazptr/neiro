package neiro.details

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import neiro.db.TestDatabase
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test

class EditWriterTest {

    private val t = TestDatabase()
    private val scope = CoroutineScope(Dispatchers.Default)
    private val writer = EditWriter(t.edits, scope)

    @AfterEach
    fun close() {
        scope.cancel()
        t.close()
    }

    private suspend fun series(id: Long) {
        t.manga(id, favorite = true)
        t.exec("UPDATE manga SET remote_memo = CAST('{}' AS BLOB) WHERE id = ?", id)
    }

    @Test
    fun `the last of what was typed is stored, also back to what it was, and the library read once`() =
        runBlocking<Unit> {
            series(1)
            series(2)
            var reads = 0
            t.db.onMihonChange("manga") { reads++ }.use {
                "Lamp Road".indices.forEach { writer.write(1, SeriesEdits(title = Edit("Lamp Road".take(it + 1)))) }
                writer.write(2, SeriesEdits(author = Edit("Me")))
                writer.settle()
            }
            t.edits.edits() shouldBe
                mapOf(1L to SeriesEdits(title = Edit("Lamp Road")), 2L to SeriesEdits(author = Edit("Me")))
            reads shouldBe 2

            writer.write(1, SeriesEdits(title = Edit("L")))
            writer.write(1, SeriesEdits.NONE)
            writer.settle()
            t.edits.edits().keys shouldBe setOf(2L)
        }

    @Test
    fun `a pause stores what is typed`() = runBlocking<Unit> {
        series(1)
        writer.write(1, SeriesEdits(author = Edit("Me")))
        val stored = t.edits.observe(1).first { !it.edits.isEmpty }
        stored.edits shouldBe SeriesEdits(author = Edit("Me"))
    }

    @Test
    fun `a banner of this phone stays out of a backup`() = runBlocking<Unit> {
        series(1)
        t.edits.change(1) { SeriesEdits(author = Edit("Me"), banner = Edit("file:///a/b")) }
        t.edits.bannerFiles() shouldBe setOf("file:///a/b")
        SeriesEdits.decoded(t.edits.encoded(listOf(1)).getValue(1)) shouldBe SeriesEdits(author = Edit("Me"))
    }
}
