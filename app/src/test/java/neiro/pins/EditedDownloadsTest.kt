package neiro.pins

import io.kotest.matchers.shouldBe
import neiro.chapters.chapterNumber
import neiro.details.Edit
import neiro.explorer.ExplorerModel
import neiro.explorer.ExplorerSelection
import neiro.explorer.ExplorerSeries
import neiro.library.SeriesKey
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith

/** Titles the user gives, changes and takes away while there are downloads: these stay with the source's title. */
@ExtendWith(PinnedApp.Phone::class)
class EditedDownloadsTest {

    /** [OLD] has three chapters, two of one name, and [NEW], in a folder of its own at the same source, two. */
    private suspend fun PinnedApp.prepare() {
        source(OLD_SOURCE, "Northwind")
        source(NEW_SOURCE, "Moonrise")
        series(OLD, OLD_SOURCE)
        series(NEW, OLD_SOURCE, title = "Lantern Bay")
        chapter(11, OLD, 1)
        chapter(12, OLD, 2)
        chapter(13, OLD, 2)
        chapter(21, NEW, 1)
        chapter(22, NEW, 2)
    }

    private suspend fun PinnedApp.edit(id: Long, title: String?) =
        data.edits.change(id) { it.copy(title = title?.let(::Edit)) }

    private suspend fun PinnedApp.load(): List<ExplorerSeries> {
        now.explorer.scan() shouldBe true
        return now.explorer.load(emptySet())
    }

    private fun PinnedApp.folders() = storage.names("/Northwind (EN)").sorted()

    @Test
    fun `an edited title keeps the downloads, over a rebuild and a restart`() = pinned {
        prepare()
        now.download(11)
        for (title in listOf("Harbour Light", "Lantern Bay", null)) {
            edit(OLD, title)
            now.manga(OLD).title shouldBe (title ?: "Ember Peak")
            now.downloaded(OLD) shouldBe setOf(11L)
            now.downloads.getDownloadCount(now.manga(OLD)) shouldBe 1
            now.index.rebuild()
            now.downloaded(OLD) shouldBe setOf(11L)
            restart(clearsCache = true)
            now.downloaded(OLD) shouldBe setOf(11L)
            now.downloaded(NEW) shouldBe emptySet()
        }
    }

    @Test
    fun `new downloads go to the source's folder, and are deleted there`() = pinned {
        prepare()
        edit(OLD, "Harbour Light")
        now.download(11)
        now.download(12)
        folders() shouldBe listOf("Ember Peak")
        now.downloaded(OLD) shouldBe setOf(11L, 12L)
        now.deleteFromSeries(OLD, 11)
        now.downloaded(OLD) shouldBe setOf(12L)
        now.deleteAllFromSeries(OLD)
        storage.dir(OLD_FOLDER) shouldBe null
    }

    @Test
    fun `two series with one edited title share no files`() = pinned {
        prepare()
        // The title of the other's folder, too
        for (title in listOf("Harbour Light", "Lantern Bay", "Ember Peak")) {
            edit(OLD, title)
            edit(NEW, title)
            now.download(11)
            now.download(21)
            now.download(22)
            storage.names(OLD_FOLDER) shouldBe listOf("Chapter 1")
            now.downloaded(OLD) shouldBe setOf(11L)
            now.downloaded(NEW) shouldBe setOf(21L, 22L)
            val rows = load()
            rows.map { it.title }.toSet() shouldBe setOf(title)
            rows.associate { it.manga?.id to it.chapters.size } shouldBe mapOf(OLD to 1, NEW to 2)
            now.explorer.delete(listOf(ExplorerSelection(rows.single { it.manga?.id == NEW })))
            now.downloaded(NEW) shouldBe emptySet()
            now.downloaded(OLD) shouldBe setOf(11L)
            now.deleteAllFromSeries(OLD)
            folders() shouldBe emptyList()
        }
    }

    @Test
    fun `chapters the source renames or drops`() = pinned {
        prepare()
        edit(OLD, "Lantern Bay")
        now.download(11)
        now.download(12)
        now.download(21)
        now.refresh(OLD, listOf(now.chapter(11).copy(name = "Chapter 1: Tide")))
        storage.names(OLD_FOLDER).sorted().first() shouldBe "Chapter 1_ Tide"
        now.index.rebuild()
        now.downloaded(OLD) shouldBe setOf(11L, 12L)
        now.kept.of(SeriesKey.of(now.manga(OLD))).keys shouldBe setOf("/c12")
        now.downloaded(NEW) shouldBe setOf(21L)
    }

    @Test
    fun `the source gives the series another title`() = pinned {
        prepare()
        edit(OLD, "Harbour Light")
        now.download(11)
        suspend fun called(title: String) {
            val manga = now.manga(OLD)
            data.exec("UPDATE manga SET remote_title = ? WHERE id = ?", title, OLD)
            now.downloads.renameManga(manga, title)
        }
        called("Tideway")
        folders() shouldBe listOf("Tideway")
        now.downloaded(OLD) shouldBe setOf(11L)
        // That of another: its files move there, each with a name of its own
        now.download(21)
        called("Lantern Bay")
        folders() shouldBe listOf("Lantern Bay")
        storage.names("/Northwind (EN)/Lantern Bay").size shouldBe 2
        now.index.rebuild()
        now.downloaded(OLD) shouldBe setOf(11L)
        now.downloaded(NEW) shouldBe setOf(21L)
        now.manga(OLD).title shouldBe "Harbour Light"
        // And out of it again
        called("Ember Peak")
        folders() shouldBe listOf("Ember Peak", "Lantern Bay")
        now.downloaded(OLD) shouldBe setOf(11L)
        now.downloaded(NEW) shouldBe setOf(21L)
    }

    @Test
    fun `an unclear file is asked about and answered`() = pinned {
        prepare()
        downloaded(OLD_FOLDER, "Chapter 2")
        now.index.rebuild()
        edit(OLD, "Lantern Bay")
        edit(NEW, "Ember Peak")
        val (series, file) = ExplorerModel.unclear(load()).single()
        series.title shouldBe "Lantern Bay"
        now.explorer.isUnclear(series, file) shouldBe true
        val choices = now.explorer.choices(series, file, emptySet())
        choices.map { it.chapter.id } shouldBe listOf(12L, 13L)
        // The title may change while it is asked about
        edit(OLD, "Harbour Light")
        now.explorer.give(series, file, choices.last()) shouldBe true
        now.downloaded(OLD) shouldBe setOf(13L)
        now.explorer.askAgain(series, file) shouldBe true
        now.explorer.leave(series, file) shouldBe true
        now.downloaded(OLD) shouldBe emptySet()
        now.explorer.delete(listOf(ExplorerSelection(series, listOf(file)))) shouldBe true
        folders() shouldBe emptyList()
    }

    @Test
    fun `Move to, onto and from series with edited titles`() = pinned {
        prepare()
        series(3, NEW_SOURCE)
        chapter(31, 3, 1)
        edit(OLD, "Harbour Light")
        edit(3, "Lantern Bay")
        now.download(11)
        now.explorer.moveTo(listOf(ExplorerSelection(load().single())), now.manga(3))
        storage.names("/Moonrise (EN)") shouldBe listOf("Ember Peak")
        now.index.rebuild()
        now.downloaded(3) shouldBe setOf(31L)
        now.downloaded(OLD) shouldBe emptySet()
    }

    @Test
    fun `Move to reads the numbers of nobody's files by the title they were named under`() = pinned {
        source(OLD_SOURCE, "Northwind")
        source(NEW_SOURCE, "Moonrise")
        series(OLD, OLD_SOURCE, title = "Area 51")
        series(NEW, NEW_SOURCE)
        edit(OLD, "Harbour Light")
        downloaded("/Northwind (EN)/Area 51", "Area 51 7")
        now.index.rebuild()
        now.explorer.moveTo(listOf(ExplorerSelection(load().single())), now.manga(NEW))
        now.chaptersOf(NEW).map { it.chapterNumber } shouldBe listOf(7.0)
    }

    @Test
    fun `a migration moves them by the sources' titles`() = pinned {
        prepare()
        series(3, NEW_SOURCE, isInLibrary = false)
        chapter(31, 3, 1)
        edit(OLD, "Lantern Bay")
        now.download(11)
        now.download(21)
        now.migrate(OLD, 3)
        now.index.rebuild()
        storage.names("/Moonrise (EN)") shouldBe listOf("Ember Peak")
        folders() shouldBe listOf("Lantern Bay")
        now.manga(3).title shouldBe "Lantern Bay"
        now.downloaded(3) shouldBe setOf(31L)
        now.downloaded(NEW) shouldBe setOf(21L)
    }
}
