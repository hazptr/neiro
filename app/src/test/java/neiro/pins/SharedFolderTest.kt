package neiro.pins

import io.kotest.matchers.shouldBe
import neiro.chapters.chapterNumber
import neiro.downloads.FileEntry
import neiro.downloads.address
import neiro.downloads.validNames
import neiro.explorer.ExplorerModel
import neiro.explorer.ExplorerSelection
import neiro.explorer.ExplorerSeries
import neiro.explorer.ExplorerStatus
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith

/** Series of one title at one source, whose downloads are in one folder: what Manage downloads shows and takes of each. */
@ExtendWith(PinnedApp.Phone::class)
class SharedFolderTest {

    /** Two in the library with a download each. */
    private suspend fun PinnedApp.prepare() {
        source(OLD_SOURCE, "Northwind")
        source(NEW_SOURCE, "Moonrise")
        series(OLD, OLD_SOURCE)
        series(NEW, OLD_SOURCE)
        chapter(11, OLD, 1)
        chapter(22, NEW, 2)
        now.download(11)
        now.download(22)
        now.index.rebuild()
    }

    private suspend fun PinnedApp.load(vararg hidden: Long): List<ExplorerSeries> {
        now.explorer.scan() shouldBe true
        return now.explorer.load(hidden.toSet())
    }

    private suspend fun PinnedApp.rows(vararg hidden: Long) =
        load(*hidden).associate { row -> row.manga?.id to row.chapters.map { it.file } }

    private suspend fun PinnedApp.browsed(id: Long) =
        data.exec("UPDATE manga SET user_favorite_at = NULL WHERE id = ?", id)

    @Test
    fun `each has its own row`() = pinned {
        prepare()
        rows() shouldBe mapOf(OLD to listOf("Chapter 1"), NEW to listOf("Chapter 2"))
        val rows = load()
        rows.map { it.key }.toSet().size shouldBe 2
        rows.all { it.sizeKnown && it.status == ExplorerStatus.NONE } shouldBe true
    }

    @Test
    fun `the row of a hidden one isn't shown, nor what may be its`() = pinned {
        prepare()
        rows(OLD) shouldBe mapOf(NEW to listOf("Chapter 2"))
        rows(NEW) shouldBe mapOf(OLD to listOf("Chapter 1"))
        rows(OLD, NEW) shouldBe emptyMap()
        chapter(23, NEW, 7)
        chapter(24, NEW, 7)
        downloaded(OLD_FOLDER, "Notes", "Chapter 7")
        now.index.rebuild()
        rows(NEW) shouldBe mapOf(OLD to listOf("Chapter 1"))
        rows() shouldBe mapOf(
            OLD to listOf("Chapter 1"),
            NEW to listOf("Chapter 2", "Chapter 7"),
            null to listOf("Notes"),
        )
    }

    @Test
    fun `an unclear one is told whose chapters have a file, in either row`() = pinned {
        prepare()
        chapter(12, OLD, 7)
        chapter(23, NEW, 7)
        downloaded(OLD_FOLDER, "Chapter 7")
        now.index.rebuild()
        now.download(23)
        val (series, file) = ExplorerModel.unclear(load()).single()
        now.explorer.choices(series, file, emptySet()).map { it.chapter.id to it.isDownloaded }.toMap() shouldBe
            mapOf(12L to false, 23L to true)
        now.explorer.choices(series, file, setOf(NEW)).map { it.chapter.id } shouldBe listOf(12L)
    }

    @Test
    fun `an unclear one that has become another's isn't given, left or deleted any more`() = pinned {
        prepare()
        chapter(12, OLD, 7)
        chapter(23, NEW, 7)
        downloaded(OLD_FOLDER, "Chapter 7")
        now.index.rebuild()
        val (series, file) = ExplorerModel.unclear(load()).single()
        val (own, other) = now.explorer.choices(series, file, emptySet()).sortedBy { it.manga.id != series.manga?.id }
        now.explorer.give(series, file, other) shouldBe true
        now.explorer.give(series, file, own) shouldBe false
        now.explorer.leave(series, file) shouldBe false
        now.explorer.delete(listOf(ExplorerSelection(series, listOf(file))), isQuiet = true) shouldBe false
        now.downloaded(other.manga.id).contains(other.chapter.id) shouldBe true
        storage.names(OLD_FOLDER) shouldBe listOf("Chapter 1", "Chapter 2", "Chapter 7")
        now.explorer.askAgain(series, file) shouldBe true
        now.explorer.choices(series, file, setOf(series.manga!!.id)) shouldBe emptyList()
        now.explorer.give(series, file, own) shouldBe true
        now.downloaded(own.manga.id).contains(own.chapter.id) shouldBe true
    }

    @Test
    fun `Delete takes its row's files`() = pinned {
        prepare()
        now.explorer.delete(listOf(ExplorerSelection(load().single { it.manga?.id == OLD })))
        storage.names(OLD_FOLDER) shouldBe listOf("Chapter 2")
        now.downloaded(NEW) shouldBe setOf(22L)
    }

    @Test
    fun `Delete of both takes the folder`() = pinned {
        prepare()
        now.explorer.delete(load().map { ExplorerSelection(it) })
        storage.dir("/Northwind (EN)") shouldBe null
    }

    @Test
    fun `Delete leaves a file that was another's by then`() = pinned {
        prepare()
        chapter(12, OLD, 7)
        chapter(23, NEW, 7)
        downloaded(OLD_FOLDER, "Chapter 7")
        now.index.rebuild()
        val old = load().single { it.manga?.id == OLD }
        val (series, file) = ExplorerModel.unclear(load()).single()
        now.explorer.give(series, file, now.explorer.choices(series, file, emptySet()).single { it.manga.id == NEW })
        now.downloaded(NEW) shouldBe setOf(22L, 23L)
        now.explorer.delete(listOf(ExplorerSelection(old)))
        storage.names(OLD_FOLDER) shouldBe listOf("Chapter 2", "Chapter 7")
    }

    /** 7 is a chapter of the second twice, with one file. Then its source has other names. */
    private suspend fun PinnedApp.renamed() {
        prepare()
        series(3, NEW_SOURCE, title = "Ember Peak")
        chapter(23, NEW, 7)
        chapter(24, NEW, 7)
        downloaded(OLD_FOLDER, "Chapter 7")
        now.index.rebuild()
        rows() shouldBe mapOf(OLD to listOf("Chapter 1"), NEW to listOf("Chapter 2", "Chapter 7"))
        now.refresh(
            NEW,
            now.chaptersOf(NEW).map { if (it.id == 22L) it else it.copy(name = "${it.name}: Title ${it.id}") },
        )
    }

    @Test
    fun `Delete of a row leaves another's unclear file once its chapters have new names`() = pinned {
        renamed()
        rows()[OLD] shouldBe listOf("Chapter 1", "Chapter 7")
        now.explorer.delete(listOf(ExplorerSelection(load().single { it.manga?.id == OLD })))
        storage.names(OLD_FOLDER) shouldBe listOf("Chapter 2", "Chapter 7")
    }

    @Test
    fun `Move to of a row leaves it too`() = pinned {
        renamed()
        now.explorer.moveTo(listOf(ExplorerSelection(load().single { it.manga?.id == OLD })), now.manga(3))
        storage.names(OLD_FOLDER) shouldBe listOf("Chapter 2", "Chapter 7")
        storage.names("/Moonrise (EN)/Ember Peak").size shouldBe 1
    }

    @Test
    fun `Delete of a row leaves it also when it fits chapters of that series by now`() = pinned {
        renamed()
        chapter(12, OLD, 7)
        chapter(13, OLD, 7)
        now.explorer.delete(listOf(ExplorerSelection(load().single { it.manga?.id == OLD })))
        storage.names(OLD_FOLDER) shouldBe listOf("Chapter 2", "Chapter 7")
    }

    @Test
    fun `Select all in the list of a row leaves it, for Delete and Move to`() =
        listOf(true, false).forEach { isDelete ->
            pinned {
                renamed()
                val row = load().single { it.manga?.id == OLD }
                val all = listOf(ExplorerSelection(row, ExplorerModel.allOf(row.chapters)))
                if (isDelete) now.explorer.delete(all) else now.explorer.moveTo(all, now.manga(3))
                storage.names(OLD_FOLDER) shouldBe listOf("Chapter 2", "Chapter 7")
            }
        }

    @Test
    fun `picked itself it goes`() = pinned {
        renamed()
        val row = load().single { it.manga?.id == OLD }
        now.explorer.delete(listOf(ExplorerSelection(row, row.chapters.filter { it.unclear != null })))
        storage.names(OLD_FOLDER) shouldBe listOf("Chapter 1", "Chapter 2")
    }

    @Test
    fun `once its chapters have new names it is offered those of both`() = pinned {
        renamed()
        val (series, file) = ExplorerModel.unclear(load()).single()
        now.explorer.choices(series, file, emptySet()).map { it.chapter.id }.toSet() shouldBe setOf(23L, 24L)
        chapter(12, OLD, 2)
        now.explorer.choices(series, file, emptySet()).map { it.chapter.id }.toSet() shouldBe setOf(12L, 23L, 24L)
        now.explorer.choices(series, file, setOf(NEW)).map { it.chapter.id } shouldBe listOf(12L)
    }

    @Test
    fun `a file that may be a hidden one's is in no row, and stays`() = pinned {
        prepare()
        chapter(12, OLD, 7)
        chapter(23, NEW, 7)
        downloaded(OLD_FOLDER, "Chapter 7")
        now.index.rebuild()
        val row = load(NEW).single()
        row.chapters.map { it.file } shouldBe listOf("Chapter 1")
        now.explorer.delete(listOf(ExplorerSelection(row)))
        storage.names(OLD_FOLDER) shouldBe listOf("Chapter 2", "Chapter 7")
    }

    @Test
    fun `what a hidden one left behind when it went to another source isn't shown`() = pinned {
        prepare()
        series(3, NEW_SOURCE)
        chapter(31, 3, 9)
        downloaded(OLD_FOLDER, "Chapter 9")
        val left = FileEntry("Chapter 9", now.manga(3).address(now.chapter(31)))
        now.provider.neiroIndex.change(OLD_FOLDER.drop(1).lowercase(), listOf(left))
        now.index.rebuild()
        rows()[null] shouldBe listOf("Chapter 9")
        rows(3) shouldBe mapOf(OLD to listOf("Chapter 1"), NEW to listOf("Chapter 2"))
    }

    @Test
    fun `Delete of what is nobody's leaves a file that was a series' by then`() = pinned {
        prepare()
        downloaded(OLD_FOLDER, "Chapter 7", "Notes")
        now.index.rebuild()
        val nobodys = load().single { it.manga == null }
        chapter(12, OLD, 7)
        now.index.rebuild()
        now.downloaded(OLD) shouldBe setOf(11L, 12L)
        now.explorer.delete(listOf(ExplorerSelection(nobodys)))
        storage.names(OLD_FOLDER) shouldBe listOf("Chapter 1", "Chapter 2", "Chapter 7")
    }

    @Test
    fun `Move to takes its row's files`() = pinned {
        prepare()
        series(3, NEW_SOURCE, title = "Lantern Bay")
        chapter(31, 3, 1)
        now.explorer.moveTo(listOf(ExplorerSelection(load().single { it.manga?.id == OLD })), now.manga(3))
        now.index.rebuild()
        now.downloaded(3) shouldBe setOf(31L)
        now.downloaded(NEW) shouldBe setOf(22L)
        storage.names(OLD_FOLDER) shouldBe listOf("Chapter 2")
    }

    @Test
    fun `Move to works from one to the other`() = pinned {
        prepare()
        chapter(21, NEW, 1)
        now.explorer.moveTo(listOf(ExplorerSelection(load().single { it.manga?.id == OLD })), now.manga(NEW))
        now.index.rebuild()
        now.downloaded(OLD) shouldBe emptySet()
        now.downloaded(NEW) shouldBe setOf(21L, 22L)
    }

    @Test
    fun `Delete all on the series page spares what a browsed one may have from before`() = pinned {
        source(OLD_SOURCE, "Northwind")
        series(OLD, OLD_SOURCE)
        series(NEW, OLD_SOURCE)
        chapter(11, OLD, 1)
        chapter(22, NEW, 2)
        browsed(NEW)
        downloaded(OLD_FOLDER, "Chapter 1", "Chapter 2")
        now.index.rebuild()
        rows() shouldBe mapOf(OLD to listOf("Chapter 1"), null to listOf("Chapter 2"))
        now.deleteAllFromSeries(OLD)
        storage.names(OLD_FOLDER) shouldBe listOf("Chapter 2")
    }

    @Test
    fun `a browsed one's download has a row of its own`() = pinned {
        prepare()
        browsed(NEW)
        load().associate { it.manga?.id to it.status } shouldBe
            mapOf(OLD to ExplorerStatus.NONE, NEW to ExplorerStatus.NOT_IN_LIBRARY)
    }

    @Test
    fun `either file of a chapter that has two moves as that chapter`() = listOf(0, 1).forEach { at ->
        pinned {
            source(OLD_SOURCE, "Northwind")
            source(NEW_SOURCE, "Moonrise")
            series(OLD, OLD_SOURCE)
            series(NEW, NEW_SOURCE)
            chapter(11, OLD, 5) { copy(name = "Extra", read = true) }
            val names = now.provider.validNames(now.chapter(11)).filterNot { it.endsWith(".cbz") }.distinct().take(2)
            downloaded(OLD_FOLDER, *names.toTypedArray())
            now.index.rebuild()
            val row = load().single()
            row.chapters.map { it.chapter?.id } shouldBe listOf(11L, 11L)
            val picked = row.chapters.filter { it.file == names[at] }
            now.explorer.moveTo(listOf(ExplorerSelection(row, picked)), now.manga(NEW))
            now.chaptersOf(NEW).map { it.chapterNumber to it.read } shouldBe listOf(5.0 to true)
            storage.names(OLD_FOLDER) shouldBe listOf(names[1 - at])
            now.downloaded(OLD) shouldBe setOf(11L)
        }
    }
}
