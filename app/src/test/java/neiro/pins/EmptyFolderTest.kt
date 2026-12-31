package neiro.pins

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith

/** A downloads folder that lists as empty: whether all was deleted, or it can't be read now. */
@ExtendWith(PinnedApp.Phone::class)
class EmptyFolderTest {

    /** Three chapters, the first one downloaded. */
    private suspend fun PinnedApp.prepare() {
        source(OLD_SOURCE, "Northwind")
        source(NEW_SOURCE, "Moonrise")
        series(OLD, OLD_SOURCE)
        (1..3).forEach { chapter(10L + it, OLD, it) }
        downloaded(OLD_FOLDER, "Chapter 1")
        now.index.rebuild()
        // Else the next one can come before the files were looked at, and nothing is known of them
        val _ = now.chapterFiles.lookAtAll()
    }

    private suspend fun PinnedApp.empty(vararg left: String) {
        storage.dir("")!!.children.clear()
        left.forEach { storage.putFile("", it, byteArrayOf()) }
        now.index.rebuild()
    }

    /** How many rows the series has once the source has given its chapters new addresses. */
    private suspend fun PinnedApp.rowsAfterNewAddresses(): Int {
        now.refresh(OLD, (1..3).map { now.chapter(10L + it).copy(id = -1, url = "/new$it") })
        return now.chaptersOf(OLD).size
    }

    @Test
    fun `with the file the app put there it was emptied, and dropped chapters leave the list`() = pinned {
        prepare()
        empty(".nomedia")
        rowsAfterNewAddresses() shouldBe 3
    }

    @Test
    fun `without anything in it dropped chapters wait`() = pinned {
        prepare()
        empty()
        rowsAfterNewAddresses() shouldBe 6
        restart()
        now.index.rebuild()
        rowsAfterNewAddresses() shouldBe 6
    }

    @Test
    fun `Reindex downloads settles that it was emptied, until something is there again`() = pinned {
        prepare()
        val folder = storage.dir("")!!.children.toMap()
        empty()
        now.chapterFiles.reindex()
        now.index.awaitIndex()
        restart()
        now.index.rebuild()
        rowsAfterNewAddresses() shouldBe 3
        storage.dir("")!!.children += folder
        now.index.rebuild()
        empty()
        now.refresh(OLD, listOf(now.chaptersOf(OLD).first()))
        now.chaptersOf(OLD).size shouldBe 3
    }

    @Test
    fun `Reindex downloads settles nothing while the folder can't be listed`() = pinned {
        prepare()
        storage.failList[""] = 1000
        now.chapterFiles.reindex()
        now.index.awaitIndex()
        storage.failList.clear()
        empty()
        rowsAfterNewAddresses() shouldBe 6
    }

    @Test
    fun `chapters of a source that wasn't known when the folders were listed wait`() = pinned {
        prepare()
        downloaded(NEW_FOLDER, "Chapter 1")
        val northwind = sites.remove(OLD_SOURCE)!!
        now.index.rebuild()
        sites[OLD_SOURCE] = northwind
        now.index.folders().keys shouldBe setOf(NEW_SOURCE)
        rowsAfterNewAddresses() shouldBe 6
    }

    @Test
    fun `a migration leaves the old entry in the library`() = pinned {
        prepare()
        series(NEW, NEW_SOURCE)
        chapter(21, NEW, 1)
        val folder = storage.dir("")!!.children.toMap()
        empty()
        now.migrate(OLD, NEW)
        now.manga(OLD).favorite shouldBe true
        storage.dir("")!!.children += folder
        now.index.rebuild()
        now.migrate(OLD, NEW)
        now.manga(OLD).favorite shouldBe false
        now.downloaded(NEW) shouldBe setOf(21L)
    }

    @Test
    fun `a migration after all was deleted by hand has nothing to move`() = pinned {
        prepare()
        series(NEW, NEW_SOURCE)
        chapter(21, NEW, 1)
        empty(".nomedia")
        now.migrate(OLD, NEW)
        now.manga(OLD).favorite shouldBe false
        now.messages() shouldBe 0
    }
}
