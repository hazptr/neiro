package neiro.pins

import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith

@ExtendWith(PinnedApp.Phone::class)
class ReviewMoreTest {
    private suspend fun PinnedApp.one() {
        source(OLD_SOURCE, "Northwind")
        source(NEW_SOURCE, "Moonrise")
        series(OLD, OLD_SOURCE)
    }

    @Test
    fun `a file nobody has yet stays so when its series is renamed onto a folder`() = pinned {
        one()
        series(NEW, OLD_SOURCE, title = "Lantern Bay")
        chapter(11, OLD, 1)
        chapter(21, NEW, 1)
        downloaded(OLD_FOLDER, "Chapter 1", "Chapter 5")
        downloaded("/Northwind (EN)/Lantern Bay", "Chapter 1")
        now.index.rebuild()
        val manga = now.manga(OLD)
        data.exec("UPDATE manga SET remote_title = 'Lantern Bay' WHERE id = ?", OLD)
        now.downloads.renameManga(manga, "Lantern Bay")
        chapter(15, OLD, 5)
        now.index.rebuild()
        now.downloaded(OLD) shouldBe setOf(11L, 15L)
    }

    @Test
    fun `a rename onto a file nobody has, in a plain folder`() = pinned("file") {
        one()
        storage.replaceOnRename = true
        chapter(11, OLD, 1)
        downloaded(OLD_FOLDER, "Chapter 1.cbz", "Chapter 2.cbz")
        now.index.rebuild()
        now.refresh(OLD, listOf(now.chapter(11).copy(name = "Chapter 2")))
        storage.names(OLD_FOLDER).size shouldBe 2
    }

    @Test
    fun `read marks of chapters whose file is unclear, once the source drops them`() = pinned {
        one()
        chapter(11, OLD, 1) { copy(read = true) }
        chapter(12, OLD, 1) { copy(read = true) }
        chapter(13, OLD, 3)
        downloaded(OLD_FOLDER, "Chapter 1")
        now.index.rebuild()
        now.refresh(OLD, listOf(now.chapter(13)))
        now.chaptersOf(OLD).size shouldBe 2
    }

    @Test
    fun `the table can't be set up`() = pinned {
        one()
        chapter(11, OLD, 1)
        downloaded(OLD_FOLDER, "Chapter 1")
        data.exec("DROP TABLE neiro_download")
        restart()
        val opened =
            runCatching {
                now.provider.findChapterDir("Chapter 1", null, "/c11", now.manga(OLD), sites.getValue(OLD_SOURCE))
            }
        opened.isSuccess shouldBe true
    }

    @Test
    fun `a downloads folder that says it is empty costs no row and no mark`() = pinned {
        one()
        chapter(11, OLD, 1) { copy(read = true) }
        chapter(12, OLD, 2) { copy(read = true) }
        chapter(13, OLD, 3)
        downloaded(OLD_FOLDER, "Chapter 1", "Chapter 2")
        now.index.rebuild()
        // Else the next one can come before the files were looked at, and nothing is known of them
        val _ = now.chapterFiles.lookAtAll()
        val root = storage.dir("")!!.children
        val files = root.toMap()
        root.clear()
        now.index.rebuild()
        val again = now.chapter(12).copy(id = -1, url = "/again", read = false)
        now.refresh(OLD, listOf(now.chapter(13), again))
        now.chaptersOf(OLD).map { it.id } shouldContainAll listOf(11L, 12L)
        root += files
        now.index.rebuild()
        now.refresh(OLD, listOf(now.chapter(13), again))
        val rows = now.chaptersOf(OLD)
        rows.filter { it.read }.map { it.url }.toSet() shouldBe setOf("/c11", "/again")
        now.downloaded(OLD) shouldBe rows.filter { it.read }.map { it.id }.toSet()
    }
}
