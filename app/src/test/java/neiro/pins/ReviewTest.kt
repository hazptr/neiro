package neiro.pins

import eu.kanade.tachiyomi.data.backup.models.BackupManga
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import neiro.downloads.ChapterAddress
import neiro.downloads.FileEntry
import neiro.downloads.KeptChapterBackup
import neiro.downloads.withoutCbz
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith

@ExtendWith(PinnedApp.Phone::class)
class ReviewTest {
    private suspend fun PinnedApp.one() {
        source(OLD_SOURCE, "Northwind")
        source(NEW_SOURCE, "Moonrise")
        series(OLD, OLD_SOURCE)
    }

    /** Delete all while the cache isn't built: the folder's other series is known in the table, but isn't in the library. */
    @Test
    fun `delete all before the cache is there`() = pinned {
        one()
        series(NEW, OLD_SOURCE)
        chapter(11, OLD, 1)
        now.download(11)
        chapter(22, NEW, 2)
        now.download(22)
        now.index.rebuild()
        data.exec("UPDATE manga SET user_favorite_at = NULL WHERE id = ?", NEW)
        // Clear cache in Android's settings, or a start before the rebuild: nothing on disk for the cache here
        storage.failList[""] = 1000
        restart()
        now.index.awaitIndex()
        storage.failList.clear()
        now.downloads.deleteManga(now.manga(OLD), sites.getValue(OLD_SOURCE))
        storage.names(OLD_FOLDER) shouldBe listOf("Chapter 2")
    }

    /** Two series of a title come back in different chunks of a restore, with a look in between. */
    @Test
    fun `a look in the middle of a restore`() {
        lateinit var backups: List<BackupManga>
        pinned {
            one()
            series(NEW, OLD_SOURCE)
            chapter(11, OLD, 1)
            chapter(21, NEW, 1)
            now.download(21)
            now.downloaded(NEW) shouldBe setOf(21L)
            // Its plain name, as one downloaded while the other had no such chapter
            backups = listOf(OLD, NEW).map { backedUp(now.manga(it)) }
            KeptChapterBackup.fill(listOf(now.manga(OLD), now.manga(NEW)), backups)
        }
        pinned {
            one()
            series(NEW, OLD_SOURCE)
            chapter(21, NEW, 1)
            now.download(21)
            chapter(11, OLD, 1)
            now.index.rebuild()
            now.downloaded(NEW) shouldBe setOf(21L)
            backups = listOf(OLD, NEW).map { backedUp(now.manga(it)) }
            KeptChapterBackup.fill(listOf(now.manga(OLD), now.manga(NEW)), backups)
        }
        pinned {
            one()
            downloaded(OLD_FOLDER, "Chapter 1")
            // The first chunk
            chapter(11, OLD, 1)
            KeptChapterBackup.restoring(backups.take(1)).restore()
            now.index.rebuild()
            // The second
            series(NEW, OLD_SOURCE)
            chapter(21, NEW, 1)
            KeptChapterBackup.restoring(backups.drop(1)).restore()
            now.index.rebuild()
            now.deleteFromSeries(OLD, 11)
            withClue("the other's file after deleting this one's chapter") {
                storage.names(OLD_FOLDER) shouldBe listOf("Chapter 1")
            }
        }
    }

    /** A folder and an archive of one chapter. */
    @Test
    fun `a chapter with a folder and an archive is deleted whole`() = pinned {
        one()
        chapter(11, OLD, 1)
        chapter(12, OLD, 2)
        downloaded(OLD_FOLDER, "Chapter 1", "Chapter 1.cbz", "Chapter 2")
        now.downloaded(OLD) shouldBe setOf(11L, 12L)
        now.deleteFromSeries(OLD, 11)
        now.index.rebuild()
        now.downloaded(OLD) shouldBe setOf(12L)
    }

    /** The new chapter has an entry from a download that never ended, and the rename onto it fails. */
    @Test
    fun `a failed rename onto a chapter with an entry of its own`() = pinned {
        one()
        now.library.enableChapterNameHash.set(true)
        val old = chapter(11, OLD, 1) { copy(read = true) }
        chapter(12, OLD, 2)
        now.download(11)
        now.library.enableChapterNameHash.set(false)
        val new = old.copy(id = -1, url = "/new")
        // Begun for the new address while hashes were on, and stopped
        now.provider.neiroIndex.change(
            "northwind (en)/ember peak",
            listOf(
                FileEntry("Chapter 1_${hashOf("/new")}", ChapterAddress(OLD_SOURCE, now.manga(OLD).url, "/new")),
            ),
        )
        storage.landAsVariant += "Chapter 1"
        now.refresh(OLD, listOf(new, now.chapter(12)))
        now.index.rebuild()
        now.downloaded(OLD).size shouldBe 1
    }

    /** One look of the app's own, by the source being renamed under another id: an old stub and the new extension. */
    @Test
    fun `two sources of one name with the same urls`() = pinned {
        source(OLD_SOURCE, "Northwind")
        source(9, "Northwind")
        series(OLD, OLD_SOURCE, url = "/ember")
        series(NEW, 9, url = "/ember")
        chapter(11, OLD, 1) { copy(url = "/1") }
        chapter(21, NEW, 1) { copy(url = "/1") }
        now.download(11)
        now.deleteFromSeries(NEW, 21)
        now.refresh(NEW, listOf(now.chapter(21).copy(name = "Chapter 1 - Landfall")))
        now.downloaded(OLD) shouldBe setOf(11L)
    }

    /** Two series in one folder whose sources give chapters the same url: one's is renamed. */
    @Test
    fun `a rename takes only its own series' file`() = pinned {
        one()
        series(NEW, OLD_SOURCE)
        chapter(11, OLD, 1) { copy(url = "/1") }
        chapter(21, NEW, 1) { copy(url = "/1", name = "Chapter One") }
        now.download(21)
        now.downloaded(NEW) shouldBe setOf(21L)
        now.refresh(OLD, listOf(now.chapter(11).copy(name = "Chapter 1 - Landfall")))
        now.downloaded(NEW) shouldBe setOf(21L)
        now.downloaded(OLD) shouldBe emptySet()
    }

    /** One chapter in the lists of two series of a title: its file's own name is the same in both. */
    @Test
    fun `chapters of one url and name in two series get a file each`() = pinned {
        one()
        series(NEW, OLD_SOURCE)
        chapter(11, OLD, 1) { copy(url = "/c") }
        chapter(21, NEW, 1) { copy(url = "/c") }
        now.download(11)
        now.download(21)
        storage.names(OLD_FOLDER).size shouldBe 2
        now.downloaded(OLD) shouldBe setOf(11L)
        now.downloaded(NEW) shouldBe setOf(21L)
        now.deleteFromSeries(OLD, 11)
        now.index.rebuild()
        now.downloaded(OLD) shouldBe emptySet()
        now.downloaded(NEW) shouldBe setOf(21L)
    }

    @Test
    fun `of an archive beside its folder the one that stays is still its chapter's`() = pinned {
        one()
        series(NEW, OLD_SOURCE)
        chapter(11, OLD, 1)
        chapter(21, NEW, 1)
        now.download(11)
        val name = storage.names(OLD_FOLDER).single()
        storage.putFile(OLD_FOLDER, "$name.cbz", "of 11".toByteArray())
        now.index.rebuild()
        now.migrate(OLD, NEW)
        now.downloaded(NEW) shouldBe setOf(21L)
        val left = storage.names(OLD_FOLDER).single { it.withoutCbz == name }
        now.provider.neiroIndex.folder("northwind (en)/ember peak")[left]?.chapter?.series shouldBe now.manga(OLD).url
    }
}
