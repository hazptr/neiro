package neiro.pins

import eu.kanade.tachiyomi.data.backup.models.BackupManga
import io.kotest.matchers.shouldBe
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.protobuf.ProtoBuf
import mihon.core.common.MangaOrdinal
import neiro.downloads.KeptChapterBackup
import neiro.downloads.Known
import neiro.explorer.ExplorerChapter
import neiro.explorer.ExplorerModel
import neiro.explorer.ExplorerSelection
import neiro.explorer.ExplorerSeries
import neiro.explorer.ExplorerStatus
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith

/** Files that may be one of several chapters: what is asked about them, and what an answer does. */
@ExtendWith(PinnedApp.Phone::class)
class UnclearFilesTest {

    /** 11 and 12 are both called "Chapter 1", as is the one file; 13 has its own, and so has 21 of another series. */
    private suspend fun PinnedApp.prepare() {
        source(OLD_SOURCE, "Northwind")
        source(NEW_SOURCE, "Moonrise")
        series(OLD, OLD_SOURCE)
        chapter(11, OLD, 1)
        chapter(12, OLD, 1)
        chapter(13, OLD, 3)
        downloaded(OLD_FOLDER, "Chapter 1", "Chapter 3")
        now.index.rebuild()
        // The look that comes with it is through: one still on its way would write after what a test does to the table
        val _ = now.chapterFiles.lookAtAll()
    }

    private suspend fun PinnedApp.load(hidden: Set<Long> = emptySet()): List<ExplorerSeries> {
        now.explorer.scan() shouldBe true
        return now.explorer.load(hidden)
    }

    private suspend fun PinnedApp.unclear(hidden: Set<Long> = emptySet()): List<Pair<ExplorerSeries, ExplorerChapter>> =
        ExplorerModel.unclear(load(hidden))

    private suspend fun PinnedApp.choices(): List<Pair<Long, Boolean>> = unclear().single().let { (series, file) ->
        now.explorer.choices(series, file, emptySet()).map { it.chapter.id to it.isDownloaded }
    }

    @Test
    fun `it is listed with its series, name and size, and counted nowhere else`() = pinned {
        prepare()
        val (series, file) = unclear().single()
        series.manga?.id shouldBe OLD
        file.file shouldBe "Chapter 1"
        (file.bytes > 0) shouldBe true
        series.status shouldBe ExplorerStatus.NONE
        choices() shouldBe listOf(11L to false, 12L to false)
        now.downloaded(OLD) shouldBe setOf(13L)
        now.downloads.getDownloadCount(now.manga(OLD)) shouldBe 1
        now.downloads.getDownloadCounts(listOf(now.manga(OLD))).values shouldBe listOf(1)
        unclear(hidden = setOf(OLD)) shouldBe emptyList()
    }

    @Test
    fun `they come by series, then by name`() = pinned {
        prepare()
        series(NEW, NEW_SOURCE, title = "Amber Coast")
        listOf(21L, 22L).forEach { chapter(it, NEW, 10) }
        listOf(23L, 24L).forEach { chapter(it, NEW, 2) }
        downloaded("/Moonrise (EN)/Amber Coast", "Chapter 10", "Chapter 2.cbz")
        now.index.rebuild()
        // By the titles that show
        val byTitle = mapOf(NEW to listOf("Chapter 2", "Chapter 10"), OLD to listOf("Chapter 1"))
            .mapKeys { (id) -> now.manga(id).title }.toSortedMap()
        unclear().map { (series, file) -> series.title to file.title } shouldBe
            byTitle.flatMap { (title, files) -> files.map { title to it } }
    }

    @Test
    fun `an answer is for good, and can be taken back`() = pinned {
        prepare()
        val (series, file) = unclear().single()
        now.explorer.give(series, file, now.explorer.choices(series, file, emptySet()).last())
        unclear() shouldBe emptyList()
        now.downloaded(OLD) shouldBe setOf(12L, 13L)
        restart()
        now.index.rebuild()
        now.downloaded(OLD) shouldBe setOf(12L, 13L)
        now.explorer.askAgain(series, file)
        now.downloaded(OLD) shouldBe setOf(13L)
        unclear().size shouldBe 1
        now.deleteFromSeries(OLD, 11, 12)
        storage.names(OLD_FOLDER) shouldBe listOf("Chapter 1", "Chapter 3")
    }

    @Test
    fun `one that has a file already says so`() = pinned {
        prepare()
        now.download(12)
        choices() shouldBe listOf(11L to false, 12L to true)
    }

    @Test
    fun `one that is left isn't asked about again, here or after a backup`() = pinned {
        prepare()
        val (series, file) = unclear().single()
        now.explorer.leave(series, file)
        suspend fun check() {
            unclear() shouldBe emptyList()
            load().single().chapters.count { it.unclear != null } shouldBe 1
            now.downloaded(OLD) shouldBe setOf(13L)
        }
        check()
        restart()
        now.index.rebuild()
        check()
        val written = listOf<BackupManga>(backedUp(now.manga(OLD)))
        KeptChapterBackup.fill(listOf(now.manga(OLD)), written)
        written.single().neiroFiles.map { it.name to it.isLeft } shouldBe listOf("Chapter 1" to true)
        data.exec("DELETE FROM neiro_download")
        restart()
        now.index.rebuild()
        unclear().size shouldBe 1
        KeptChapterBackup.restoring(written).restore()
        // Asked and left: what the backup says wins over the look here, which only says what the name does
        now.index.rebuild()
        check()
        now.explorer.askAgain(series, file)
        unclear().size shouldBe 1
    }

    @Test
    fun `the last chapter it may be is asked about all the same, without any all without a file are`() = pinned {
        prepare()
        now.refresh(OLD, listOf(now.chapter(11), now.chapter(13)))
        choices() shouldBe listOf(11L to false)
        now.refresh(OLD, listOf(now.chapter(11).copy(name = "Prologue"), now.chapter(13)))
        choices() shouldBe listOf(11L to false)
    }

    @Test
    fun `with all chapters downloaded and none it fits, it is asked about with all`() = pinned {
        prepare()
        now.refresh(OLD, now.chaptersOf(OLD).map { it.copy(name = "${it.name}: Title ${it.id}") })
        now.download(11, 12)
        choices().toSet() shouldBe setOf(11L to true, 12L to true, 13L to true)
    }

    @Test
    fun `an answer for a chapter whose address has changed isn't taken`() = pinned {
        prepare()
        val (series, file) = unclear().single()
        val choice = now.explorer.choices(series, file, emptySet()).first()
        now.refresh(
            OLD,
            now.chaptersOf(OLD).map {
                if (it.id ==
                    choice.chapter.id
                ) {
                    it.copy(id = -1, url = "/new", name = "Prologue", number = MangaOrdinal.parse("0"))
                } else {
                    it
                }
            },
        )
        now.explorer.give(series, file, choice) shouldBe false
        now.index.rebuild()
        unclear().size shouldBe 1
    }

    @Test
    fun `an answer for a chapter that was downloaded by then isn't taken`() = pinned {
        prepare()
        val (series, file) = unclear().single()
        val choice = now.explorer.choices(series, file, emptySet()).first()
        now.download(choice.chapter.id)
        now.explorer.give(series, file, choice) shouldBe false
        now.deleteFromSeries(OLD, choice.chapter.id)
        storage.names(OLD_FOLDER) shouldBe listOf("Chapter 1", "Chapter 3")
    }

    @Test
    fun `an answer taken back leaves one that wasn't to be asked about so`() = pinned {
        prepare()
        unclear().single().let { (series, file) -> now.explorer.leave(series, file) }
        val series = load().single()
        val left = series.chapters.single { it.unclear?.known == Known.LEFT }
        now.explorer.give(series, left, now.explorer.choices(series, left, emptySet()).first()) shouldBe true
        now.explorer.askAgain(series, left) shouldBe true
        load().single().chapters.mapNotNull { it.unclear?.known } shouldBe listOf(Known.LEFT)
    }

    @Test
    fun `nothing is said of a file that is gone`() = pinned {
        prepare()
        val (series, file) = unclear().single()
        val choice = now.explorer.choices(series, file, emptySet()).first()
        storage.dir(OLD_FOLDER)!!.children.remove("Chapter 1")
        now.explorer.give(series, file, choice) shouldBe false
        now.explorer.leave(series, file) shouldBe false
        now.explorer.askAgain(series, file) shouldBe false
        now.explorer.isUnclear(series, file) shouldBe false
    }

    @Test
    fun `it can still be answered once its chapters have other names`() = pinned {
        prepare()
        now.refresh(
            OLD,
            listOf(11L, 12L).map { now.chapter(it).copy(name = "Chapter 1: Title $it") } + now.chapter(13),
        )
        choices() shouldBe listOf(11L to false, 12L to false)
        val (series, file) = unclear().single()
        now.explorer.give(series, file, now.explorer.choices(series, file, emptySet()).last())
        now.downloaded(OLD) shouldBe setOf(12L, 13L)
        unclear() shouldBe emptyList()
    }

    /** Two called "Extra", 5 unread and 9 read, with one file, and a chapter 3. */
    private suspend fun PinnedApp.extras() {
        source(OLD_SOURCE, "Northwind")
        series(OLD, OLD_SOURCE)
        chapter(11, OLD, 5) { copy(name = "Extra") }
        chapter(12, OLD, 9) { copy(name = "Extra", read = true) }
        chapter(13, OLD, 3)
        downloaded(OLD_FOLDER, "Extra")
        now.index.rebuild()
    }

    @Test
    fun `chapters that share it keep their own marks when they get new addresses`() = pinned {
        extras()
        val list = now.chaptersOf(OLD).map { it.copy(id = -1, url = "/new${it.id}", read = false) }
        now.refresh(OLD, list)
        now.chaptersOf(OLD).filter { it.read }.map { it.url } shouldBe listOf("/new12")
    }

    @Test
    fun `chapters that share it keep their own marks when the source leaves them out once`() =
        listOf(false, true).forEach { isLeft ->
            pinned {
                extras()
                if (isLeft) unclear().single().let { (series, file) -> now.explorer.leave(series, file) }
                val all = now.chaptersOf(OLD)
                now.refresh(OLD, listOf(now.chapter(13)))
                now.refresh(OLD, all)
                now.chaptersOf(OLD).filter { it.read }.map { it.url } shouldBe listOf("/c12")
            }
        }

    @Test
    fun `one that is left goes with all of its series, also when an older version wrote it`() =
        listOf(false, true).forEach { isOld ->
            pinned {
                prepare()
                unclear().single().let { (series, file) -> now.explorer.leave(series, file) }
                if (isOld) {
                    data.exec("UPDATE neiro_download SET may_be = NULL")
                    restart()
                }
                now.deleteAllFromSeries(OLD)
                storage.names("/Northwind (EN)") shouldBe emptyList()
            }
        }

    @Test
    fun `one that may be another series' and is left stays, also after a backup without that one`() {
        lateinit var backup: BackupManga
        pinned {
            prepare()
            series(NEW, OLD_SOURCE)
            chapter(21, NEW, 1)
            data.exec("DELETE FROM neiro_download")
            restart()
            now.index.rebuild()
            unclear().single().let { (series, file) -> now.explorer.leave(series, file) }
            now.deleteAllFromSeries(OLD)
            storage.names(OLD_FOLDER) shouldBe listOf("Chapter 1")
            val written = backedUp(now.manga(OLD))
            KeptChapterBackup.fill(listOf(now.manga(OLD)), listOf(written))
            backup = ProtoBuf.decodeFromByteArray(ProtoBuf.encodeToByteArray(written))
        }
        pinned {
            prepare()
            KeptChapterBackup.restoring(listOf(backup)).restore()
            now.index.rebuild()
            now.deleteAllFromSeries(OLD)
            storage.names(OLD_FOLDER) shouldBe listOf("Chapter 1")
        }
    }

    /** Both in the library, of one title, with a "Chapter 1" each and one file of that name. */
    private suspend fun PinnedApp.two() {
        source(OLD_SOURCE, "Northwind")
        series(OLD, OLD_SOURCE)
        series(NEW, OLD_SOURCE)
        chapter(11, OLD, 1)
        chapter(21, NEW, 1)
        downloaded(OLD_FOLDER, "Chapter 1")
        now.index.rebuild()
        val _ = now.chapterFiles.lookAtAll()
    }

    /** As an older version has them in the table, and wrote them in a backup. */
    private suspend fun PinnedApp.olderRows() {
        data.exec("UPDATE neiro_download SET may_be = NULL")
        restart()
        now.index.rebuild()
    }

    private suspend fun PinnedApp.backup(id: Long, isOld: Boolean = false): BackupManga {
        val written = backedUp(now.manga(id))
        KeptChapterBackup.fill(listOf(now.manga(id)), listOf(written))
        if (isOld) written.neiroFiles.forEach { it.series = emptyList() }
        return ProtoBuf.decodeFromByteArray(ProtoBuf.encodeToByteArray(written))
    }

    @Test
    fun `one of an older version stays another's too when that one's chapter has a new name since`() =
        listOf(false, true).forEach { isRenamed ->
            pinned {
                two()
                data.exec("UPDATE chapter SET remote_name = 'Chapter 1 - The Harbour' WHERE id = 11")
                olderRows()
                val manga = now.manga(NEW)
                if (isRenamed) {
                    now.files.beforeRenaming(manga, "Lantern Bay")
                    data.exec("UPDATE manga SET remote_title = 'Lantern Bay' WHERE id = ?", NEW)
                    now.downloads.renameManga(manga, "Lantern Bay")
                } else {
                    now.deleteAllFromSeries(NEW)
                }
                storage.names(OLD_FOLDER) shouldBe listOf("Chapter 1")
            }
        }

    @Test
    fun `one of an older version stays another's too when that one gets a new title after the first start`() = pinned {
        two()
        olderRows()
        now.chapterFiles.findSeries()
        data.exec("UPDATE manga SET remote_title = 'Lantern Bay' WHERE id = ?", OLD)
        now.deleteAllFromSeries(NEW)
        storage.names(OLD_FOLDER) shouldBe listOf("Chapter 1")
    }

    @Test
    fun `a restore leaves one between two of which one has left the library`() = pinned {
        two()
        data.exec("UPDATE manga SET user_favorite_at = NULL WHERE id = ?", NEW)
        // One that says nothing of the file
        KeptChapterBackup.restoring(listOf<BackupManga>(backedUp(now.manga(OLD)))).restore()
        now.index.rebuild()
        now.deleteAllFromSeries(OLD)
        storage.names(OLD_FOLDER) shouldBe listOf("Chapter 1")
    }

    @Test
    fun `one between two outside the library stays so when a restore brings one with two chapters it fits`() = pinned {
        two()
        chapter(12, OLD, 1)
        data.exec("UPDATE manga SET user_favorite_at = NULL")
        val restore = KeptChapterBackup.restoring(listOf<BackupManga>(backedUp(now.manga(OLD))))
        data.exec("UPDATE manga SET user_favorite_at = 1 WHERE id = ?", OLD)
        restore.restore()
        now.index.rebuild()
        now.deleteAllFromSeries(OLD)
        storage.names(OLD_FOLDER) shouldBe listOf("Chapter 1")
    }

    @Test
    fun `one of a single series is still that after a backup, though another of the title was browsed`() = pinned {
        prepare()
        unclear().single().let { (series, file) -> now.explorer.leave(series, file) }
        val written = backup(OLD)
        data.exec("DELETE FROM neiro_download")
        restart()
        series(NEW, OLD_SOURCE, isInLibrary = false)
        chapter(21, NEW, 1)
        KeptChapterBackup.restoring(listOf(written)).restore()
        now.index.rebuild()
        now.deleteAllFromSeries(OLD)
        storage.names("/Northwind (EN)") shouldBe emptyList()
    }

    @Test
    fun `an old backup in two parts makes it both's, also with a look in between`() = pinned {
        two()
        val parts = listOf(OLD, NEW).map { backup(it, isOld = true) }
        data.exec("DELETE FROM neiro_download")
        // The second part's series isn't there yet
        data.exec("UPDATE manga SET remote_title = 'Lantern Bay' WHERE id = ?", NEW)
        restart()
        KeptChapterBackup.restoring(parts.take(1)).restore()
        now.index.rebuild()
        val _ = now.chapterFiles.of(now.manga(OLD))
        data.exec(
            "UPDATE manga SET remote_title = (SELECT remote_title FROM manga WHERE id = ?) WHERE id = ?",
            OLD,
            NEW,
        )
        KeptChapterBackup.restoring(parts.drop(1)).restore()
        now.deleteAllFromSeries(OLD)
        storage.names(OLD_FOLDER) shouldBe listOf("Chapter 1")
    }

    @Test
    fun `chapters that share it keep their own marks while the downloads can't be listed`() = pinned {
        extras()
        storage.failList[""] = 1000
        now.index.rebuild()
        now.refresh(OLD, listOf(now.chapter(13)))
        now.chaptersOf(OLD).map { it.id }.toSet() shouldBe setOf(11L, 12L, 13L)
        now.chaptersOf(OLD).filter { it.read }.map { it.id } shouldBe listOf(12L)
    }

    @Test
    fun `Delete takes the file alone`() = pinned {
        prepare()
        val (series, file) = unclear().single()
        now.explorer.delete(listOf(ExplorerSelection(series, listOf(file))))
        storage.names(OLD_FOLDER) shouldBe listOf("Chapter 3")
        now.chaptersOf(OLD).size shouldBe 3
        load().single().chapters.map { it.file } shouldBe listOf("Chapter 3")
    }

    @Test
    fun `it doesn't hold the old entry back when its series is migrated`() = pinned {
        prepare()
        series(NEW, NEW_SOURCE)
        chapter(21, NEW, 1)
        chapter(23, NEW, 3)
        now.migrate(OLD, NEW)
        now.manga(OLD).favorite shouldBe false
        now.downloaded(NEW) shouldBe setOf(23L)
        storage.names(OLD_FOLDER) shouldBe listOf("Chapter 1")
    }

    @Test
    fun `alone in its folder it holds nothing back either`() = pinned {
        prepare()
        now.deleteFromSeries(OLD, 13)
        series(NEW, NEW_SOURCE)
        chapter(21, NEW, 1)
        now.migrate(OLD, NEW)
        now.manga(OLD).favorite shouldBe false
        storage.names(OLD_FOLDER) shouldBe listOf("Chapter 1")
    }

    @Test
    fun `an answer that couldn't be stored says so, and the file stays unclear`() = pinned {
        prepare()
        val (series, file) = unclear().single()
        val choice = now.explorer.choices(series, file, emptySet()).first()
        listOf("INSERT", "UPDATE").forEach {
            data.exec("CREATE TRIGGER full_$it BEFORE $it ON neiro_download BEGIN SELECT RAISE(ABORT, 'full'); END")
        }
        now.explorer.give(series, file, choice) shouldBe false
        now.explorer.leave(series, file) shouldBe false
        unclear().size shouldBe 1
        listOf("INSERT", "UPDATE").forEach { data.exec("DROP TRIGGER full_$it") }
        now.explorer.give(series, file, choice) shouldBe true
        unclear() shouldBe emptyList()
        now.explorer.askAgain(series, file) shouldBe true
        unclear().size shouldBe 1
    }

    @Test
    fun `a quiet Delete says only to its caller that it is done`() = pinned {
        prepare()
        val (series, file) = unclear().single()
        val _ = now.messages()
        now.explorer.delete(listOf(ExplorerSelection(series, listOf(file))), isQuiet = true) shouldBe true
        now.messages() shouldBe 0
        storage.names(OLD_FOLDER) shouldBe listOf("Chapter 3")
    }

    @Test
    fun `a chapter it may be comes with the one before it`() = pinned {
        prepare()
        now.refresh(
            OLD,
            listOf(
                now.chapter(13),
                now.chapter(12).copy(number = null),
                now.chapter(11).copy(url = "/two", name = "Two", number = MangaOrdinal.parse("2")),
                now.chapter(11).copy(number = null),
            ),
        )
        val (series, file) = unclear().single()
        now.explorer.choices(series, file, emptySet()).map { it.before?.name } shouldBe listOf("Two", null)
    }
}
