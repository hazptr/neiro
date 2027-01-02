package neiro.downloads

import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import neiro.data.db.NeiroSchema
import neiro.db.TestDatabase
import neiro.library.SeriesKey
import org.junit.jupiter.api.Test
import kotlin.random.Random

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
            DownloadIndex.whose("One", library, others).let { Triple(it.chapter, it.known, it.series) }
        // One of the library has it, whoever else would
        whose(mine, none) shouldBe Triple(address(1), Known.NAME, setOf(series))
        whose(mine, theirs) shouldBe Triple(address(1), Known.NAME, setOf(series))
        whose(mineTwice, theirs) shouldBe Triple(null, Known.NAME, setOf(series))
        whose(mine + theirs, none) shouldBe Triple(null, Known.NAME, setOf(series, other))
        // None of the library does
        whose(none, mine) shouldBe Triple(address(1), Known.NAME, setOf(series))
        whose(none, mineTwice) shouldBe Triple(null, Known.NAME, setOf(series))
        whose(none, mine + theirs) shouldBe Triple(null, Known.NAME, setOf(series, other))
        whose(none, none) shouldBe Triple(null, Known.NOBODY, emptySet<SeriesKey>())
    }

    @Test
    fun `what a delete of all of a series takes, and what a new folder of it`() = index { index ->
        /** Alone in its folder, then with another there: whether each takes the file. */
        suspend fun taken(entry: FileEntry): List<Boolean> {
            index.change(folder, listOf(entry))
            val files = index.folder(folder)
            return listOf(emptySet(), setOf(other)).flatMap { others ->
                listOf(files.isSurely("One", series, others + series), files.isComing("One", series, others))
            }
        }
        taken(FileEntry("One", address(1))) shouldBe listOf(true, true, true, true)
        taken(FileEntry("One", address(1, "/m/2"))) shouldBe listOf(false, false, false, false)
        taken(FileEntry("One", null, Known.NOBODY)) shouldBe listOf(true, true, false, false)
        // However it is known
        listOf(Known.NAME, Known.LEFT, Known.SAID).forEach { known ->
            fun unclear(vararg mayBe: SeriesKey) = FileEntry("One", null, known, mayBe.toSet())
            taken(unclear(series)) shouldBe listOf(true, true, true, true)
            taken(unclear(series, other)) shouldBe listOf(false, true, false, false)
            taken(unclear(other)) shouldBe listOf(false, false, false, false)
            taken(unclear()) shouldBe listOf(true, true, false, false)
        }
    }

    @Test
    fun `a file that fitted no chapter is only for sure of a series that was there then`() {
        val nobody = FileEntry("One", null, Known.NOBODY)
        val left = nobody.copy(mayBe = setOf(series))
        val (own, others) = listOf("/m/1", "/m/2").map { FileEntry("One", address(1, it), Known.NAME) }
        listOf(nobody, own, others).map { it.after(nobody) } shouldBe listOf(nobody, own, others)
        listOf(nobody, own).map { it.after(left) } shouldBe listOf(left, own)
        others.after(left) shouldBe FileEntry("One", null, Known.NAME, setOf(series, other))
    }

    /** As the callers decided it until now: the series page, Manage downloads and a rename. */
    private fun before(
        files: FolderFiles,
        names: List<String>,
        wanted: Wanted,
        asked: List<String>,
        owners: Set<SeriesKey>,
    ) = when (wanted) {
        is Wanted.All if asked.isEmpty() -> {
            val own = wanted.series!!
            val taken = names.filter { files.isSurely(it, own, owners) }
            taken to (taken.size == names.size && (owners + files.series).all { it == own })
        }

        is Wanted.All, is Wanted.Picked -> {
            val isWhole = wanted is Wanted.All
            val key = if (wanted is Wanted.All) wanted.series else (wanted as Wanted.Picked).series
            names.filter { name ->
                val of = files[name]?.chapter?.of
                if (isWhole || key == null) {
                    (name in asked || (key != null && of == key)) && files.isSurely(name, key, owners)
                } else {
                    name in asked && (of == null || of == key)
                }
            } to null
        }

        is Wanted.OfChapters -> names.filter { it in asked } to null

        is Wanted.Leaving -> {
            val others = files.series + owners - wanted.series
            val isShared = (files.series + wanted.sharing).any { it != wanted.series }
            names.filter { files.isComing(it, wanted.series, others) }.let { taken ->
                taken to (!isShared && taken.size == names.size)
            }
        }
    }

    @Test
    fun `what may be taken of a folder is as each caller had it`() = index { index ->
        val all = listOf(series, other, SeriesKey(1, "/m/3"))
        val random = Random(9)
        fun some(of: List<SeriesKey>) = of.filterTo(HashSet()) { random.nextInt(3) == 0 }
        repeat(20_000) {
            val names = List(random.nextInt(1, 5)) { "File $it" }
            val entries = names.mapNotNull { name ->
                when (random.nextInt(5)) {
                    0 -> null
                    1 -> FileEntry(name, null, Known.NOBODY)
                    2 -> FileEntry(name, null, Known.entries[random.nextInt(3)], some(all))
                    else -> all.random(random).let { FileEntry(name, ChapterAddress(it.source, it.url, name)) }
                }
            }
            val files = FolderFiles.NONE.with(emptyList(), entries, isGuess = false)
            val owners = some(all)
            val key = all.random(random).takeIf { random.nextInt(4) > 0 }
            val asked = names.filter { random.nextBoolean() }
            // The files of a chapter are found by the index: never another's, nor unclear
            val found = asked.filter { files[it]?.chapter?.of == series || files.isOpen(it) }
            listOfNotNull(
                key?.let { Wanted.All(it) to emptyList() },
                (Wanted.All(key, asked) to asked).takeIf { asked.isNotEmpty() },
                Wanted.Picked(key, asked) to asked,
                Wanted.OfChapters(series, found) to found,
                key?.let { one -> Wanted.Leaving(one, owners.filterTo(HashSet()) { random.nextBoolean() }) to names },
            ).forEach { (wanted, asked) ->
                val (taken, isFolder) = before(files, names, wanted, asked, owners)
                val now = files.taken(folder, names, wanted, owners)
                withClue("$entries, $wanted, $owners") {
                    now.files shouldBe taken
                    isFolder?.let { now.isFolder shouldBe it }
                }
            }
        }
        index.folders() shouldBe emptySet()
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
        index.folder(folder)["Same"]!!.series shouldBe setOf(series)
        index.chaptersMoved(series, mapOf("/c/1" to "/d/1"))
        index.seriesMoved(mapOf(series to SeriesKey(2, "/n/1")))
        val after = mapOf(
            "One" to ChapterAddress(2, "/n/1", "/d/1"),
            "Two" to ChapterAddress(2, "/n/1", "/c/2"),
            "Same" to null,
            "Other" to address(1, "/m/2"),
        )
        all(index) shouldBe after
        index.folder(folder)["Same"]!!.series shouldBe setOf(SeriesKey(2, "/n/1"))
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
    fun `the series an unclear file may be of only get more by a backup, and none named says nothing`() =
        index { index ->
            suspend fun filled(was: FileEntry?, vararg named: SeriesKey): FileEntry {
                index.change(folder, listOfNotNull(was), remove = listOf("One"))
                index.fill(folder, listOf(FileEntry("One", null, Known.SAID, named.toSet())), of = other)
                val _ = all(index)
                return index.folder(folder)["One"]!!
            }
            fun unclear(known: Known, vararg mayBe: SeriesKey) = FileEntry("One", null, known, mayBe.toSet())
            filled(null) shouldBe unclear(Known.SAID)
            filled(null, series, other) shouldBe unclear(Known.SAID, series, other)
            filled(FileEntry("One", address(1), Known.NAME)) shouldBe unclear(Known.SAID, series, other)
            listOf(Known.NAME, Known.SAID).forEach {
                filled(unclear(it, series)) shouldBe unclear(Known.SAID, series, other)
            }
            filled(unclear(Known.LEFT, series)) shouldBe unclear(Known.LEFT, series, other)
            filled(FileEntry("One", address(1))) shouldBe FileEntry("One", address(1))
        }

    @Test
    fun `a file whose name fitted no chapter is looked at again when asked to`() = index { index ->
        index.look("mine", "One")
        index.folder(folder).all.map { it.known } shouldBe listOf(Known.NOBODY, Known.NAME)
        val here: suspend (Set<String>) -> Map<String, Set<SeriesKey>> = { mapOf(folder to setOf(series)) }
        index.lookAgain(setOf(series), setOf(series), here)
        index.folder(folder)["mine"] shouldBe null
        all(index) shouldBe mapOf("One" to address(1))
        // Nor is a guess kept for a series that was only looked at
        index.change(folder, said("Two", address(2)))
        index.lookAgain(emptySet(), emptySet(), here)
        all(index) shouldBe mapOf("Two" to address(2))
        // Unless that has another folder by now: another here would get it
        listOf(setOf(series), setOf(series, other)).forEach { mayBe ->
            index.change(folder, listOf(FileEntry("One", null, Known.NAME, mayBe)))
            index.lookAgain(emptySet(), setOf(other)) { mapOf(folder to setOf(other)) }
            all(index) shouldBe mapOf("Two" to address(2), "One" to null)
        }
        // Nor if one was in the library before
        index.lookAgain(setOf(series), setOf(series)) { mapOf(folder to setOf(series, other)) }
        all(index) shouldBe mapOf("Two" to address(2), "One" to null)
        index.lookAgain(emptySet(), setOf(other)) { mapOf(folder to setOf(series, other)) }
        all(index) shouldBe mapOf("Two" to address(2))
    }

    @Test
    fun `an update keeps what was known, and finds out later whose an unclear file is`() = runTest {
        TestDatabase().use { app ->
            app.db.ready()
            app.exec("ALTER TABLE neiro_download DROP COLUMN may_be")
            app.exec("UPDATE neiro_schema SET version = 1 WHERE name = 'neiro_download'")
            app.exec("INSERT INTO neiro_download VALUES ('$folder', 'one', 'One', 1, 1, '/m/1', '/c/1')")
            app.exec("INSERT INTO neiro_download VALUES ('$folder', 'same', 'Same', 2, NULL, NULL, NULL)")
            NeiroSchema.app.setup(app.driver)
            val index = DownloadIndex(app.db)
            index.load()
            app.all(index) shouldBe mapOf("One" to address(1), "Same" to null)
            index.fill(folder, listOf(FileEntry("Same", null, Known.LEFT, setOf(series))))
            app.all(index) shouldBe mapOf("One" to address(1), "Same" to null)
            index.folder(folder)["Same"] shouldBe FileEntry("Same", null, Known.LEFT, setOf(series))
        }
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
