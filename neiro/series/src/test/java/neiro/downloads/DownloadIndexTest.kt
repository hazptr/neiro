package neiro.downloads

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import neiro.db.TestDatabase
import neiro.library.SeriesKey
import org.junit.jupiter.api.Test

class DownloadIndexTest {

    private val folder = DownloadIndex.folderKey("Source", "Title")
    private val series = SeriesKey(1, "/m/1")

    private fun address(chapter: Int, series: String = "/m/1") = ChapterAddress(1, series, "/c/$chapter")

    /** Chapter [chapter], called [name] by the site. */
    private fun candidate(chapter: Int, name: String) =
        DownloadCandidate(address(chapter), own = listOf("${name}_h$chapter"), shared = listOf(name))

    private val candidates =
        listOf(candidate(1, "One"), candidate(2, "Two"), candidate(3, "Same"), candidate(4, "Same"))

    /** A look at the files [names]. */
    private suspend fun DownloadIndex.look(vararg names: String, of: List<DownloadCandidate> = candidates) = fill(
        folder,
        DownloadIndex.match(names.toList(), of).filterValues { it.isNotEmpty() }.mapValues { it.value.singleOrNull() },
    )

    /** Whose each file is, by the table as by memory. */
    private suspend fun TestDatabase.all(index: DownloadIndex): Map<String, ChapterAddress?> {
        val inMemory = index.folder(folder).all.associate { it.name to it.chapter }
        val stored = DownloadIndex(db).also { it.load() }
        stored.folder(folder).all.associate { it.name to it.chapter } shouldBe inMemory
        return inMemory
    }

    private fun index(test: suspend TestDatabase.(DownloadIndex) -> Unit) = runTest {
        TestDatabase().use { app -> app.test(DownloadIndex(app.db)) }
    }

    @Test
    fun `a look finds files by their names, and nobody's where several chapters are called so`() = index { index ->
        index.look("One", "Two_h2.cbz", "Same", "Same_h4", "mine")
        all(index) shouldBe
            mapOf("One" to address(1), "Two_h2" to address(2), "Same" to null, "Same_h4" to address(4))
        index.folder(folder).unknown(setOf("One", "mine")) shouldBe setOf("mine")
        index.folder(folder).of("/c/3").shouldBeEmpty()
        index.folder(folder).of("/c/4") shouldBe listOf("Same_h4")
        index.folder(folder).of("/c/4", SeriesKey(1, "/m/2")).shouldBeEmpty()
    }

    @Test
    fun `an unclear name stays so, an unknown one is looked up again, and a file keeps its chapter`() = index { index ->
        index.look("Same", "New", "One")
        index.look("Same", "New", "One", of = listOf(candidate(3, "Same"), candidate(5, "New"), candidate(9, "One")))
        all(index) shouldBe mapOf("Same" to null, "New" to address(5), "One" to address(1))
    }

    @Test
    fun `what is stored is found in any case, by its entry first`() = index { index ->
        index.look("one", "Same")
        val stored = setOf("ONE", "Same", "Two", "Other")
        val files = index.folder(folder)
        files.of("/c/1", stored) { listOf("One") } shouldBe setOf("ONE")
        files.of("/c/2", stored) { listOf("Two", "Two_h2") } shouldBe setOf("Two")
        files.of("/c/3", stored) { listOf("Same") } shouldBe emptySet()
        // It isn't there any more
        files.of("/c/1", setOf("Same")) { emptyList() } shouldBe emptySet()
        // Nothing is known of this folder yet
        FolderFiles.NONE.of("/c/3", stored) { listOf("Same") } shouldBe setOf("Same")
    }

    @Test
    fun `a file has one entry however its name is written`() = index { index ->
        index.change(folder, put = mapOf("Été.cbz" to address(1)))
        index.change(folder, put = mapOf("ÉTÉ" to address(2)))
        all(index) shouldBe mapOf("ÉTÉ" to address(2))
        index.change(folder, put = mapOf("Two" to address(2)), remove = listOf("été.CBZ"))
        all(index) shouldBe mapOf("Two" to address(2))
        index.change(folder, remove = listOf("Two"))
        all(index) shouldBe emptyMap()
    }

    @Test
    fun `a series counts what isn't another's`() = index { index ->
        val stored = setOf("One", "Same", "mine", "b")
        index.look("One", "Same")
        index.folder(folder).count(stored, series) shouldBe 4
        index.change(folder, put = mapOf("b" to address(7, "/m/2")))
        index.folder(folder).count(stored, series) shouldBe 3
        index.folder(folder).count(stored, SeriesKey(1, "/m/2")) shouldBe 3
        index.foldersOf(series) shouldBe setOf(folder)
    }

    @Test
    fun `a new download is called so that only it can be meant`() = index { index ->
        fun name(candidate: DownloadCandidate) = DownloadIndex.nameFor(candidate, candidates, index.folder(folder))
        name(candidates[0]) shouldBe "One"
        name(candidates[2]) shouldBe "Same_h3"
        // Its own from before
        index.change(folder, put = mapOf("One" to address(1)))
        name(candidates[0]) shouldBe "One"
        // Taken by a chapter its source has dropped, or by who knows
        listOf(address(9), null).forEach {
            index.change(folder, put = mapOf("one" to it))
            name(candidates[0]) shouldBe "One_h1"
        }
    }

    @Test
    fun `files follow their series and folders`() = index { index ->
        index.look("One", "Two", "Same")
        index.change(folder, put = mapOf("Other" to address(1, "/m/2")))
        index.chaptersMoved(series, mapOf("/c/1" to "/d/1"))
        index.seriesMoved(mapOf(series to SeriesKey(2, "/n/1")))
        val after = mapOf(
            "One" to ChapterAddress(2, "/n/1", "/d/1"),
            "Two" to ChapterAddress(2, "/n/1", "/c/2"),
            "Same" to null,
            "Other" to address(1, "/m/2"),
        )
        all(index) shouldBe after
        val to = DownloadIndex.folderKey("Source", "New title")
        index.renamingFolders({ if (it == folder) to else null }) { false }
        all(index) shouldBe after
        index.renamingFolders({ if (it == folder) to else null }) {
            index.folder(to).all.size shouldBe 4
            true
        }
        all(index) shouldBe emptyMap()
        index.folder(to).all.associate { it.name to it.chapter } shouldBe after
    }

    @Test
    fun `what is rolled back isn't known either`() = index { index ->
        index.look("One")
        runCatching {
            db.transaction {
                index.change(folder, put = mapOf("Two" to address(2)), remove = listOf("One"))
                error("No")
            }
        }
        all(index) shouldBe mapOf("One" to address(1))
    }
}
