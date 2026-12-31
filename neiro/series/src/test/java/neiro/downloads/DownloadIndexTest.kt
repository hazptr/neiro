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
        DownloadIndex.match(names.filter(folder(folder)::isOpen), of).map { (name, fits) ->
            DownloadIndex.whose(name, fits)
        },
    )

    private fun said(name: String, chapter: ChapterAddress?) = listOf(FileEntry(name, chapter))

    /** Whose each file is, by the table as by memory. */
    private suspend fun TestDatabase.all(index: DownloadIndex): Map<String, ChapterAddress?> {
        val inMemory = index.folder(folder).all
        DownloadIndex(db).also { it.load() }.folder(folder).all.toSet() shouldBe inMemory.toSet()
        return inMemory.filter { it.known != Known.NOBODY }.associate { it.name to it.chapter }
    }

    private fun index(test: suspend TestDatabase.(DownloadIndex) -> Unit) = runTest {
        TestDatabase().use { app -> app.test(DownloadIndex(app.db)) }
    }

    @Test
    fun `a look finds files by their names, and nobody's where several chapters are called so`() = index { index ->
        index.look("One", "Two_h2.cbz", "Same", "Same_h4", "mine")
        all(index) shouldBe
            mapOf("One" to address(1), "Two_h2" to address(2), "Same" to null, "Same_h4" to address(4))
        listOf("One", "Same", "mine", "new").filter(index.folder(folder)::isOpen) shouldBe listOf("mine", "new")
        index.folder(folder).of(address(3)).shouldBeEmpty()
        index.folder(folder).of(address(4)) shouldBe listOf("Same_h4")
        index.folder(folder).of(address(4, "/m/2")).shouldBeEmpty()
    }

    private val other = SeriesKey(1, "/m/2")
    private val mine = setOf(address(1))
    private val mineTwice = setOf(address(1), address(2))
    private val theirs = setOf(address(1, "/m/2"))
    private val none = emptySet<ChapterAddress>()

    @Test
    fun `whose a file is, by whose chapters its name fits`() {
        fun whose(library: Set<ChapterAddress>, others: Set<ChapterAddress>) =
            DownloadIndex.whose("One", library, others).let { it.chapter to it.known }
        // One of the library has it, whoever else would
        whose(mine, none) shouldBe (address(1) to Known.NAME)
        whose(mine, theirs) shouldBe (address(1) to Known.NAME)
        whose(mineTwice, theirs) shouldBe (null to Known.NAME)
        whose(mine + theirs, none) shouldBe (null to Known.SEVERAL)
        // None of the library does
        whose(none, mine) shouldBe (address(1) to Known.NAME)
        whose(none, mineTwice) shouldBe (null to Known.NAME)
        whose(none, mine + theirs) shouldBe (null to Known.SEVERAL)
        whose(none, none) shouldBe (null to Known.NOBODY)
    }

    @Test
    fun `what a delete of all of a series takes, and what a new folder of it`() = index { index ->
        /** Alone in its folder, then with another there: whether each takes the file, whose name fits [fits] now. */
        suspend fun taken(entry: FileEntry, fits: Set<ChapterAddress> = mine): List<Boolean> {
            index.change(folder, listOf(entry))
            val files = index.folder(folder)
            return listOf(emptySet(), setOf(other)).flatMap { others ->
                listOf(files.isSurely("One", series, others + series), files.isComing("One", series, others) { fits })
            }
        }
        fun unclear(known: Known) = FileEntry("One", null, known)
        taken(FileEntry("One", address(1))) shouldBe listOf(true, true, true, true)
        taken(FileEntry("One", address(1, "/m/2"))) shouldBe listOf(false, false, false, false)
        taken(unclear(Known.NOBODY)) shouldBe listOf(true, true, false, false)
        taken(unclear(Known.NAME), mineTwice) shouldBe listOf(true, true, false, true)
        taken(unclear(Known.NAME), mine + theirs) shouldBe listOf(true, true, false, false)
        taken(unclear(Known.NAME), none) shouldBe listOf(true, true, false, false)
        listOf(Known.SEVERAL, Known.LEFT, Known.SAID).forEach {
            taken(unclear(it)) shouldBe listOf(false, true, false, false)
        }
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
        val stored = setOf("ONE", "ONE.cbz", "Same", "Two", "Other")
        val files = index.folder(folder)
        files.of(address(1), stored) { listOf("One") } shouldBe setOf("ONE", "ONE.cbz")
        files.of(address(2), stored) { listOf("two", "Two_h2") } shouldBe setOf("Two")
        files.of(address(3), stored) { listOf("Same") } shouldBe emptySet()
        // It isn't there any more
        files.of(address(1), setOf("Same")) { emptyList() } shouldBe emptySet()
        // Nothing is known of this folder yet
        FolderFiles.NONE.of(address(3), stored) { listOf("Same") } shouldBe setOf("Same")
    }

    @Test
    fun `a file has one entry however its name is written`() = index { index ->
        index.change(folder, put = said("Été.cbz", address(1)))
        index.change(folder, put = said("ÉTÉ", address(2)))
        all(index) shouldBe mapOf("ÉTÉ" to address(2))
        index.change(folder, put = said("Two", address(2)), remove = listOf("été.CBZ"))
        all(index) shouldBe mapOf("Two" to address(2))
        index.change(folder, remove = listOf("Two"))
        all(index) shouldBe emptyMap()
    }

    @Test
    fun `a series counts what isn't another's`() = index { index ->
        val stored = setOf("One", "Same", "mine", "b")
        index.look("One", "mine")
        index.folder(folder).count(stored, series) shouldBe 4
        // An unclear one counts for none
        index.look("Same")
        index.folder(folder).count(stored, series) shouldBe 3
        index.change(folder, put = said("b", address(7, "/m/2")))
        index.folder(folder).count(stored, series) shouldBe 2
        index.folder(folder).count(stored, SeriesKey(1, "/m/2")) shouldBe 2
    }

    @Test
    fun `a new download is called so that only it can be meant`() = index { index ->
        fun name(candidate: DownloadCandidate) =
            DownloadIndex.nameFor(candidate.shared.first(), candidate, candidates, index.folder(folder))
        name(candidates[0]) shouldBe "One"
        name(candidates[2]) shouldBe "Same_h3"
        // Its own from before
        index.change(folder, put = said("One", address(1)))
        name(candidates[0]) shouldBe "One"
        // Taken by a chapter its source has dropped, or by who knows
        listOf(address(9), null).forEach {
            index.change(folder, put = said("one", it))
            name(candidates[0]) shouldBe "One_h1"
        }
        // The chapter of another series with the same url has that one
        index.change(folder, put = said("One_h1", address(1, "/m/2")))
        name(candidates[0]) shouldBe "One_h1 (2)"
    }

    @Test
    fun `files follow their series and folders`() = index { index ->
        index.look("One", "Two", "Same")
        index.change(folder, put = said("Other", address(1, "/m/2")))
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
                index.change(folder, put = said("Two", address(2)), remove = listOf("One"))
                error("No")
            }
        }
        all(index) shouldBe mapOf("One" to address(1))
    }

    @Test
    fun `what was said outranks a look and a backup`() = index { index ->
        index.look("One", "Same", "mine")
        index.change(folder, listOf(FileEntry("Same", null, Known.LEFT), FileEntry("Two", address(9))))
        // A backup, over what was only guessed
        index.fill(folder, listOf("One", "Same", "Two", "mine").map { FileEntry(it, address(7)) })
        all(index) shouldBe
            mapOf("One" to address(7), "Same" to null, "mine" to address(7), "Two" to address(9))
        index.folder(folder)["same.cbz"]!!.known shouldBe Known.LEFT
    }

    @Test
    fun `a file whose name fitted no chapter is looked at again when asked to`() = index { index ->
        index.look("mine", "One")
        index.folder(folder).all.map { it.known } shouldBe listOf(Known.NOBODY, Known.NAME)
        index.lookAgain(setOf(address(1).of))
        index.folder(folder)["mine"] shouldBe null
        all(index) shouldBe mapOf("One" to address(1))
        // Nor is a guess kept for a series that was only looked at
        index.change(folder, said("Two", address(2)))
        index.lookAgain(emptySet())
        all(index) shouldBe mapOf("Two" to address(2))
    }

    @Test
    fun `without its table it knows what this run found out`() = runTest {
        TestDatabase().use { app ->
            app.db.ready()
            app.exec("DROP TABLE neiro_download")
            val index = DownloadIndex(app.db)
            index.look("One")
            index.change(folder, put = said("Two", address(9)), remove = listOf("One"))
            index.folder(folder).all shouldBe said("Two", address(9))
        }
    }
}
