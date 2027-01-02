package neiro.pins

import eu.kanade.tachiyomi.data.backup.models.BackupManga
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import neiro.downloads.KeptChapterBackup
import neiro.downloads.KeptRow
import neiro.explorer.ExplorerSelection
import neiro.library.SeriesKey
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith

/** What nobody can say whose it is, in a folder two series share or come to share, goes with neither's delete. */
@ExtendWith(PinnedApp.Phone::class)
class WhoseFileTest {

    private val bay = "/Northwind (EN)/Lantern Bay"

    private suspend fun PinnedApp.prepare() {
        source(OLD_SOURCE, "Northwind")
        series(OLD, OLD_SOURCE)
        chapter(11, OLD, 1)
        chapter(12, OLD, 2)
    }

    private suspend fun PinnedApp.rename(id: Long, title: String) {
        val manga = now.manga(id)
        now.files.beforeRenaming(manga, title)
        data.exec("UPDATE manga SET remote_title = ? WHERE id = ?", title, id)
        now.downloads.renameManga(manga, title)
    }

    @Test
    fun `a file that fitted no chapter there isn't that of a series which comes to the folder`() = pinned {
        prepare()
        series(NEW, OLD_SOURCE, title = "Lantern Bay")
        chapter(21, NEW, 1)
        downloaded(OLD_FOLDER, "Chapter 1", "Chapter 2")
        downloaded(bay, "Chapter 1", "Chapter 2")
        now.index.rebuild()
        rename(OLD, "Lantern Bay")
        now.downloaded(OLD) shouldBe setOf(11L, 12L)
        now.deleteFromSeries(OLD, 12)
        storage.names(bay).toSet() shouldBe setOf("Chapter 1", "Chapter 1_${hashOf("/c11")}", "Chapter 2")
    }

    @Test
    fun `nor is one in a folder no series was named for`() = pinned {
        prepare()
        downloaded(OLD_FOLDER, "Chapter 1")
        downloaded(bay, "Chapter 2")
        now.index.rebuild()
        rename(OLD, "Lantern Bay")
        now.deleteAllFromSeries(OLD)
        storage.names(bay) shouldBe listOf("Chapter 2")
    }

    @Test
    fun `and one that fitted none of its own isn't the other's there`() = pinned {
        prepare()
        series(NEW, OLD_SOURCE, title = "Lantern Bay")
        chapter(21, NEW, 1)
        chapter(29, NEW, 9)
        downloaded(OLD_FOLDER, "Chapter 9")
        downloaded(bay, "Chapter 1")
        now.index.rebuild()
        rename(OLD, "Lantern Bay")
        storage.names(bay) shouldContain "Chapter 9"
        now.deleteFromSeries(NEW, 29)
        storage.names(bay) shouldContain "Chapter 9"
    }

    @Test
    fun `one that fits a chapter no longer on the source and another series' is unclear`() = pinned {
        prepare()
        series(NEW, OLD_SOURCE)
        chapter(21, NEW, 1)
        now.index.awaitIndex()
        val _ = now.kept.update(SeriesKey.of(now.manga(OLD))) { mapOf("/c11" to KeptRow(pending = true)) }
        downloaded(OLD_FOLDER, "Chapter 1")
        now.index.rebuild()
        now.downloaded(OLD) shouldBe emptySet()
        now.downloaded(NEW) shouldBe emptySet()
        now.deleteAllFromSeries(OLD)
        storage.names(OLD_FOLDER) shouldBe listOf("Chapter 1")
    }

    @Test
    fun `a library series' file stays its own when one only browsed is opened before the first look`() = pinned {
        prepare()
        series(NEW, OLD_SOURCE, isInLibrary = false)
        chapter(21, NEW, 1)
        now.index.awaitIndex()
        downloaded(OLD_FOLDER, "Chapter 1")
        now.deleteFromSeries(NEW, 21)
        now.index.rebuild()
        now.downloaded(OLD) shouldBe setOf(11L)
    }

    /** A left "Bonus" in a folder it shared with B, and came back to it. */
    private suspend fun PinnedApp.leaveBonus() {
        prepare()
        series(NEW, OLD_SOURCE)
        chapter(21, NEW, 5)
        downloaded(OLD_FOLDER, "Chapter 1", "Bonus")
        now.index.rebuild()
        rename(OLD, "Lantern Bay")
        rename(OLD, "Ember Peak")
        storage.names(OLD_FOLDER) shouldContain "Bonus"
    }

    @Test
    fun `a file left behind isn't for sure of who was there as its series came back`() = pinned {
        leaveBonus()
        now.deleteAllFromSeries(NEW)
        storage.names(OLD_FOLDER) shouldContain "Bonus"
        rename(NEW, "Tideway")
        storage.names(OLD_FOLDER) shouldContain "Bonus"
    }

    @Test
    fun `and can be deleted when it is picked itself`() = pinned {
        leaveBonus()
        now.explorer.scan()
        val row = now.explorer.load(emptySet()).single { it.chapters.any { file -> file.file == "Bonus" } }
        row.manga shouldBe null
        now.explorer.delete(listOf(ExplorerSelection(row, row.chapters)))
        storage.names(OLD_FOLDER) shouldNotContain "Bonus"
    }

    @Test
    fun `a restore doesn't give a file to a series that came to the folder of one only browsed`() = pinned {
        prepare()
        series(NEW, OLD_SOURCE, title = "Lantern Bay", isInLibrary = false)
        chapter(21, NEW, 1)
        downloaded(bay, "Chapter 2")
        now.index.rebuild()
        rename(OLD, "Lantern Bay")
        KeptChapterBackup.restoring(listOf<BackupManga>(backedUp(now.manga(OLD)))).restore()
        now.index.rebuild()
        now.deleteFromSeries(OLD, 12)
        storage.names(bay) shouldBe listOf("Chapter 2")
    }

    @Test
    fun `nor does a folder that couldn't be listed before its title was saved`() = pinned {
        prepare()
        series(NEW, OLD_SOURCE, title = "Lantern Bay")
        chapter(21, NEW, 1)
        downloaded(OLD_FOLDER, "Chapter 1")
        now.index.rebuild()
        downloaded(bay, "Chapter 2")
        val manga = now.manga(OLD)
        storage.failList[bay] = 100
        now.files.beforeRenaming(manga, "Lantern Bay")
        storage.failList.clear()
        data.exec("UPDATE manga SET remote_title = ? WHERE id = ?", "Lantern Bay", OLD)
        now.downloads.renameManga(manga, "Lantern Bay")
        now.index.rebuild()
        now.deleteFromSeries(OLD, 12)
        storage.names(bay) shouldContain "Chapter 2"
    }
}
