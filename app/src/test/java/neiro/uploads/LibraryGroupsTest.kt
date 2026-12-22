package neiro.uploads

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import neiro.db.TestDatabase
import neiro.library.HiddenSeries
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class LibraryGroupsTest {

    private val t = TestDatabase()

    @BeforeEach
    fun setUp() {
        // No locked views
        HiddenSeries.publish(emptySet(), emptySet())
    }

    @AfterEach
    fun tearDown() = t.close()

    private suspend fun chapter(id: Long, mangaId: Long, scanlators: String) {
        t.chapter(id, mangaId)
        t.exec("UPDATE chapter SET remote_scanlators = ? WHERE id = ?", scanlators, id)
    }

    @Test
    fun `every group on a library title's chapters, once ignoring case, sorted`() = runTest {
        t.manga(1, favorite = true)
        t.manga(2, favorite = true)
        t.manga(3)
        chapter(10, 1, """["Night Owls","Relay Scans"]""")
        chapter(11, 1, """[" Night Owls ",""]""")
        chapter(12, 1, """["night owls"]""")
        chapter(20, 2, """["alpha"]""")
        chapter(21, 2, "[]")
        chapter(30, 3, """["Not In Library"]""")

        // Which spelling of a case-only duplicate stays is up to the query's order
        LibraryGroups(t.db).all().map { it.replace("night owls", "Night Owls") } shouldBe
            listOf("alpha", "Night Owls", "Relay Scans")
    }

    @Test
    fun `no library titles, no groups`() = runTest {
        t.manga(1)
        chapter(10, 1, """["Relay Scans"]""")
        LibraryGroups(t.db).all().shouldBeEmpty()
    }
}
