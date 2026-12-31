package neiro.pins

import eu.kanade.tachiyomi.data.backup.models.BackupManga
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.mockk.mockk
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.protobuf.ProtoBuf
import neiro.details.sourceTitle
import neiro.downloads.FileEntry
import neiro.downloads.KeptChapterBackup
import neiro.downloads.Known
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.updates.model.UpdatesWithRelations
import kotlin.time.Instant

/**
 * Which files are found for a chapter by name, by the index and on the storage: what an index of its own has to keep.
 */
@ExtendWith(PinnedApp.Phone::class)
class FilesByNameTest {

    private suspend fun PinnedApp.oneSeries() {
        source(OLD_SOURCE, "Northwind")
        source(NEW_SOURCE, "Moonrise")
        series(OLD, OLD_SOURCE)
    }

    /** The chapters of [id] found on the storage itself. */
    private suspend fun PinnedApp.onStorage(id: Long = OLD): Set<Long> {
        val manga = now.manga(id)
        return now.chapterFiles.stored(manga, sites.getValue(manga.source), now.chaptersOf(id))
    }

    private fun Chapter.inUpdates(manga: Manga) = UpdatesWithRelations(
        mangaId = manga.id,
        mangaTitle = manga.title,
        chapterId = id,
        chapterName = name,
        scanlator = scanlator,
        chapterUrl = url,
        read = read,
        bookmark = bookmark,
        lastPageRead = lastPageRead,
        sourceId = manga.source,
        dateFetch = Instant.DISTANT_PAST,
        coverData = mockk(),
        sourceTitle = manga.sourceTitle,
    )

    /** Whether each of [names], alone in the folder, is found for the chapter 11: by the index, and on the storage. */
    private fun found(
        names: List<String>,
        prepare: suspend PinnedApp.() -> Unit,
    ): Map<String, Pair<Boolean, Boolean>> = names.associateWith { name ->
        lateinit var found: Pair<Boolean, Boolean>
        pinned {
            oneSeries()
            prepare(this)
            downloaded(OLD_FOLDER, name)
            found = (11L in now.downloaded(OLD)) to (11L in onStorage())
            val manga = now.manga(OLD)
            val chapter = now.chapter(11)
            now.seriesFiles.isDownloaded(manga, chapter) shouldBe found.first
            now.seriesFiles.isDownloaded(chapter.inUpdates(manga)) shouldBe found.first
            now.seriesFiles.isStored(manga, chapter, sites.getValue(manga.source)) shouldBe found.second
        }
        found
    }

    private val hash = hashOf("/c11")
    private val both = true to true
    private val none = false to false

    @Test
    fun `a chapter without a group`() {
        found(
            listOf(
                "Chapter 1", "Chapter 1.cbz", "Chapter 1_$hash", "Chapter 1_$hash.cbz",
                "chapter 1", "Chapter 1.zip", "Chapter 1 (1)", "Chapter 1_tmp", "Chapter 1_${hashOf("/other")}", "1",
            ),
        ) { chapter(11, OLD, 1) } shouldBe mapOf(
            "Chapter 1" to both,
            "Chapter 1.cbz" to both,
            "Chapter 1_$hash" to both,
            "Chapter 1_$hash.cbz" to both,
            "chapter 1" to both,
            "Chapter 1.zip" to none,
            "Chapter 1 (1)" to none,
            "Chapter 1_tmp" to none,
            "Chapter 1_${hashOf("/other")}" to none,
            "1" to none,
        )
    }

    @Test
    fun `a chapter of one group, and of two together`() {
        found(listOf("Harbour_Chapter 1", "Harbour_Chapter 1_$hash", "Chapter 1", "Lantern_Chapter 1")) {
            chapter(11, OLD, 1, "Harbour")
        } shouldBe mapOf(
            "Harbour_Chapter 1" to both,
            "Harbour_Chapter 1_$hash" to both,
            "Chapter 1" to none,
            "Lantern_Chapter 1" to none,
        )
        found(listOf("Harbour, Lantern_Chapter 1", "Harbour_Chapter 1", "Lantern, Harbour_Chapter 1")) {
            chapter(11, OLD, 1) { copy(scanlators = listOf("Harbour", "Lantern")) }
        } shouldBe mapOf(
            "Harbour, Lantern_Chapter 1" to both,
            "Harbour_Chapter 1" to none,
            "Lantern, Harbour_Chapter 1" to none,
        )
    }

    @Test
    fun `a name with what a file can't have, and one not in ASCII`() {
        found(listOf("Ch_1_ What_", "Ch:1/ What?", "Ch_1_ What", "Ch_1_ What__$hash")) {
            chapter(11, OLD, 1) { copy(name = "Ch:1/ What?") }
        } shouldBe mapOf(
            "Ch_1_ What_" to both,
            "Ch:1/ What?" to none,
            "Ch_1_ What" to none,
            "Ch_1_ What__$hash" to both,
        )
        found(listOf("Capítulo 1", "Capc3adtulo 1", "Capitulo 1")) {
            chapter(11, OLD, 1) { copy(name = "Capítulo 1") }
        } shouldBe mapOf("Capítulo 1" to both, "Capc3adtulo 1" to both, "Capitulo 1" to none)
    }

    @Test
    fun `the settings for names change what new files are called, not what is found`() {
        listOf(false, true).forEach { isAscii ->
            listOf(false, true).forEach { isHashed ->
                found(listOf("Capítulo 1", "Capc3adtulo 1", "Capítulo 1_$hash", "Capc3adtulo 1_$hash")) {
                    now.library.disallowNonAsciiFilenames.set(isAscii)
                    now.library.enableChapterNameHash.set(isHashed)
                    chapter(11, OLD, 1) { copy(name = "Capítulo 1") }
                }.values.toSet() shouldBe setOf(both)
            }
        }
    }

    @Test
    fun `several uploads of a chapter have a file each, one that may be of either of two is neither's`() = pinned {
        oneSeries()
        chapter(11, OLD, 1, "Harbour")
        chapter(12, OLD, 1, "Lantern")
        chapter(13, OLD, 1, "Lantern")
        chapter(14, OLD, 1)
        downloaded(OLD_FOLDER, "Lantern_Chapter 1")
        now.downloaded(OLD) shouldBe emptySet()
        onStorage() shouldBe emptySet()
        downloaded(OLD_FOLDER, "Chapter 1", "Harbour_Chapter 1")
        now.index.rebuild()
        now.downloaded(OLD) shouldBe setOf(11L, 14L)
        onStorage() shouldBe setOf(11L, 14L)
    }

    @Test
    fun `same names with the url's hash are told apart, and a file without one is nobody's`() = pinned {
        oneSeries()
        now.library.enableChapterNameHash.set(true)
        chapter(11, OLD, 1)
        chapter(12, OLD, 1)
        downloaded(OLD_FOLDER, "Chapter 1_$hash")
        now.downloaded(OLD) shouldBe setOf(11L)
        downloaded(OLD_FOLDER, "Chapter 1")
        now.index.rebuild()
        now.downloaded(OLD) shouldBe setOf(11L)
        onStorage() shouldBe setOf(11L)
    }

    // Renames

    /** The source calls the chapter 11 [to] now, while [prepare]d; what is in the folder then, and what is found. */
    private fun renamed(
        files: List<String>,
        prepare: suspend PinnedApp.() -> Unit = {},
        to: Chapter.() -> Chapter,
    ): Pair<List<String>, Set<Long>> {
        lateinit var after: Pair<List<String>, Set<Long>>
        pinned {
            oneSeries()
            chapter(11, OLD, 1, "Harbour")
            chapter(12, OLD, 2, "Harbour")
            downloaded(OLD_FOLDER, *files.toTypedArray())
            prepare(this)
            now.refresh(OLD, now.chaptersOf(OLD).map { if (it.id == 11L) it.to() else it })
            after = storage.names(OLD_FOLDER).sorted() to now.downloaded(OLD)
            now.index.rebuild()
            withClue("What the index has is what is there") { now.downloaded(OLD) shouldBe after.second }
        }
        return after
    }

    @Test
    fun `a chapter with a new name or group at its source takes its file along`() {
        renamed(listOf("Harbour_Chapter 1.cbz")) { copy(name = "Chapter 1 - Landfall") } shouldBe
            (listOf("Harbour_Chapter 1 - Landfall.cbz") to setOf(11L))
        renamed(listOf("Harbour_Chapter 1")) { copy(scanlators = listOf("Lantern")) } shouldBe
            (listOf("Lantern_Chapter 1") to setOf(11L))
        renamed(listOf("Harbour_Chapter 1_$hash")) { copy(name = "Chapter 1 - Landfall") } shouldBe
            (listOf("Harbour_Chapter 1 - Landfall") to setOf(11L))
    }

    @Test
    fun `renamed onto the name of another's file, the file gets the name only its url gives`() {
        renamed(listOf("Harbour_Chapter 1", "Harbour_Chapter 2")) { copy(name = "Chapter 2") } shouldBe
            (listOf("Harbour_Chapter 2", "Harbour_Chapter 2_$hash") to setOf(11L, 12L))
    }

    @Test
    fun `a chapter with a new url and its old name still has its file, by a row of its own`() = pinned {
        oneSeries()
        val was = chapter(11, OLD, 1, "Harbour")
        downloaded(OLD_FOLDER, "Harbour_Chapter 1")
        now.refresh(OLD, listOf(was.copy(url = "/new")))
        val new = now.chaptersOf(OLD).single()
        new.url shouldBe "/new"
        now.downloaded(OLD) shouldBe setOf(new.id)
    }

    @Test
    fun `a chapter its source drops keeps its file under the name only its url gives`() = pinned {
        oneSeries()
        val stays = chapter(12, OLD, 2, "Harbour")
        chapter(11, OLD, 1, "Harbour")
        downloaded(OLD_FOLDER, "Harbour_Chapter 1")
        now.refresh(OLD, listOf(stays))
        storage.names(OLD_FOLDER) shouldBe listOf("Harbour_Chapter 1_$hash")
        now.downloaded(OLD) shouldBe setOf(11L)
        now.kept.shown(now.manga(OLD)).keys shouldBe setOf("/c11")
    }

    @Test
    fun `a renamed series takes its folder along, one renamed without it loses its files`() = pinned {
        oneSeries()
        chapter(11, OLD, 1)
        downloaded(OLD_FOLDER, "Chapter 1")
        now.downloaded(OLD) shouldBe setOf(11L)
        now.downloads.renameManga(now.manga(OLD), "Ember Summit")
        data.exec("UPDATE manga SET remote_title = 'Ember Summit' WHERE id = ?", OLD)
        storage.names("/Northwind (EN)") shouldBe listOf("Ember Summit")
        now.downloaded(OLD) shouldBe setOf(11L)
        onStorage() shouldBe setOf(11L)

        data.exec("UPDATE manga SET remote_title = 'Ember Crest' WHERE id = ?", OLD)
        now.downloaded(OLD) shouldBe emptySet()
        onStorage() shouldBe emptySet()
    }

    @Test
    fun `a backup has the files whose names say something else, and a new install knows them by it`() {
        lateinit var backup: BackupManga
        val names = arrayOf("Chapter 1", "Chapter 3", "Chapter 1_${hashOf("/c12")}")
        pinned {
            oneSeries()
            chapter(11, OLD, 1)
            downloaded(OLD_FOLDER, *names)
            now.downloaded(OLD) shouldBe setOf(11L)
            chapter(12, OLD, 1)
            chapter(13, OLD, 3)
            now.index.rebuild()
            now.downloaded(OLD) shouldBe setOf(11L, 12L, 13L)
            val written = backedUp(now.manga(OLD))
            KeptChapterBackup.fill(listOf(now.manga(OLD)), listOf(written))
            written.neiroFiles.map { it.name to it.chapter } shouldBe listOf("Chapter 1" to "/c11")
            backup = ProtoBuf.decodeFromByteArray(ProtoBuf.encodeToByteArray(written))
        }
        pinned {
            oneSeries()
            listOf(11L to 1, 12L to 1, 13L to 3).forEach { (id, number) -> chapter(id, OLD, number) }
            downloaded(OLD_FOLDER, *names)
            now.downloaded(OLD) shouldBe setOf(12L, 13L)
            KeptChapterBackup.restoring(listOf(backup)).restore()
            now.downloaded(OLD) shouldBe setOf(11L, 12L, 13L)
        }
    }

    /** Renames the series [id], as when its source calls it [title] now. */
    private suspend fun PinnedApp.renameSeries(id: Long, title: String) {
        val manga = now.manga(id)
        now.files.beforeRenaming(manga, title)
        data.exec("UPDATE manga SET remote_title = ? WHERE id = ?", title, id)
        now.downloads.renameManga(manga, title)
    }

    @Test
    fun `a series renamed onto another's folder brings its files there, and each has its own`() = pinned {
        oneSeries()
        series(NEW, OLD_SOURCE, title = "Lantern Bay")
        chapter(11, OLD, 1)
        chapter(12, OLD, 2)
        chapter(21, NEW, 1)
        downloaded(OLD_FOLDER, "Chapter 1", "Chapter 2.cbz", "Notes")
        downloaded("/Northwind (EN)/Lantern Bay", "Chapter 1", "Chapter 5")
        now.index.awaitIndex()
        renameSeries(OLD, "Lantern Bay")
        repeat(2) {
            storage.names("/Northwind (EN)") shouldBe listOf("Lantern Bay")
            storage.names("/Northwind (EN)/Lantern Bay").toSet() shouldBe
                setOf("Chapter 1", "Chapter 5", "Chapter 1_$hash", "Chapter 2.cbz", "Notes")
            now.downloaded(OLD) shouldBe setOf(11L, 12L)
            now.downloaded(NEW) shouldBe setOf(21L)
            now.index.rebuild()
        }
    }

    @Test
    fun `a file that may be of either of two outside the library goes with neither once one is renamed`() = pinned {
        oneSeries()
        data.exec("UPDATE manga SET user_favorite_at = NULL WHERE id = ?", OLD)
        series(NEW, OLD_SOURCE, isInLibrary = false)
        chapter(11, OLD, 1)
        chapter(12, OLD, 2)
        chapter(21, NEW, 1)
        chapter(23, NEW, 3)
        // Without the files, so that the look that comes with it has none to look at
        now.index.awaitIndex()
        downloaded(OLD_FOLDER, "Chapter 1", "Chapter 2", "Chapter 3")
        renameSeries(OLD, "Lantern Bay")
        now.index.rebuild()
        now.downloaded(OLD) shouldBe setOf(12L)
        now.downloaded(NEW) shouldBe setOf(23L)
        now.deleteAllFromSeries(OLD)
        now.deleteFromSeries(NEW, 21)
        now.refresh(NEW, listOf(now.chapter(23)))
        now.deleteAllFromSeries(NEW)
        storage.names(OLD_FOLDER) shouldBe listOf("Chapter 1")
    }

    @Test
    fun `the files of one that left the library stay when the library's of its title is renamed`() =
        listOf(false, true).forEach { isLookedAt ->
            pinned {
                oneSeries()
                series(NEW, OLD_SOURCE, isInLibrary = false)
                chapter(11, OLD, 1)
                chapter(25, NEW, 5)
                now.index.awaitIndex()
                downloaded(OLD_FOLDER, "Chapter 1", "Chapter 5")
                if (isLookedAt) {
                    now.index.rebuild()
                    val _ = now.chapterFiles.lookAtAll()
                }
                renameSeries(OLD, "Lantern Bay")
                now.downloaded(OLD) shouldBe setOf(11L)
                now.deleteAllFromSeries(OLD)
                now.downloaded(NEW) shouldBe setOf(25L)
                storage.names(OLD_FOLDER) shouldBe listOf("Chapter 5")
            }
        }

    @Test
    fun `renamed onto the folder of two, it leaves the files of the one that left the library`() = pinned {
        oneSeries()
        series(NEW, OLD_SOURCE, title = "Lantern Bay")
        series(3, OLD_SOURCE, title = "Lantern Bay", isInLibrary = false)
        chapter(13, OLD, 3)
        chapter(21, NEW, 1)
        chapter(33, 3, 3)
        now.index.awaitIndex()
        downloaded(OLD_FOLDER, "Chapter 3")
        downloaded("/Northwind (EN)/Lantern Bay", "Chapter 1", "Chapter 3")
        renameSeries(OLD, "Lantern Bay")
        now.deleteFromSeries(OLD, 13)
        storage.names("/Northwind (EN)/Lantern Bay") shouldBe listOf("Chapter 1", "Chapter 3")
        now.downloaded(3) shouldBe setOf(33L)
    }

    @Test
    fun `a series renamed out of a folder it shares takes only its own files`() = pinned {
        oneSeries()
        series(NEW, OLD_SOURCE)
        chapter(11, OLD, 1)
        chapter(12, OLD, 2)
        chapter(21, NEW, 1)
        chapter(23, NEW, 3)
        downloaded(OLD_FOLDER, "Chapter 1", "Chapter 2", "Chapter 3")
        now.index.awaitIndex()
        renameSeries(OLD, "Lantern Bay")
        storage.names(OLD_FOLDER) shouldBe listOf("Chapter 1", "Chapter 3")
        storage.names("/Northwind (EN)/Lantern Bay") shouldBe listOf("Chapter 2")
        now.downloaded(OLD) shouldBe setOf(12L)
        now.downloaded(NEW) shouldBe setOf(23L)
        now.deleteAllFromSeries(NEW)
        storage.names(OLD_FOLDER) shouldBe listOf("Chapter 1")
    }

    @Test
    fun `a renamed series takes its own unclear file along, and leaves one that may be another's`() = pinned {
        oneSeries()
        series(NEW, OLD_SOURCE)
        listOf(11L to 1, 12L to 2, 13L to 2).forEach { (id, number) -> chapter(id, OLD, number) }
        chapter(21, NEW, 1)
        now.index.awaitIndex()
        downloaded(OLD_FOLDER, "Chapter 1", "Chapter 2")
        // As it was written when that didn't say between whom
        now.provider.neiroIndex.change(OLD_FOLDER.drop(1).lowercase(), listOf(FileEntry("Chapter 1", null, Known.NAME)))
        renameSeries(OLD, "Lantern Bay")
        storage.names("/Northwind (EN)/Lantern Bay") shouldBe listOf("Chapter 2")
        now.deleteAllFromSeries(NEW)
        storage.names(OLD_FOLDER) shouldBe listOf("Chapter 1")
        now.deleteAllFromSeries(OLD)
        storage.names("/Northwind (EN)") shouldBe listOf("Ember Peak")
    }

    @Test
    fun `the unclear file of a series that has another title by now isn't deleted with the one left in its folder`() =
        listOf(false, true).forEach { isInLibrary ->
            pinned {
                oneSeries()
                series(NEW, OLD_SOURCE)
                chapter(12, OLD, 2)
                chapter(13, OLD, 2)
                chapter(21, NEW, 1)
                downloaded(OLD_FOLDER, "Chapter 1", "Chapter 2")
                now.index.rebuild()
                now.downloaded(NEW) shouldBe setOf(21L)
                if (isInLibrary) {
                    // The app ends before the files follow
                    now.files.beforeRenaming(now.manga(OLD), "Lantern Bay")
                } else {
                    // Browse lists it so: no files follow
                    data.exec("UPDATE manga SET user_favorite_at = NULL WHERE id = ?", OLD)
                }
                data.exec("UPDATE manga SET remote_title = 'Lantern Bay' WHERE id = ?", OLD)
                restart()
                now.index.rebuild()
                now.deleteAllFromSeries(NEW)
                storage.names(OLD_FOLDER) shouldBe listOf("Chapter 2")
            }
        }

    @Test
    fun `a file two series outside the library may have is the one's a backup brings there, while both are here`() =
        listOf(false, true).forEach { isOtherGone ->
            pinned {
                oneSeries()
                data.exec("UPDATE manga SET user_favorite_at = NULL WHERE id = ?", OLD)
                series(NEW, OLD_SOURCE, isInLibrary = false)
                chapter(11, OLD, 1)
                chapter(21, NEW, 1)
                downloaded(OLD_FOLDER, "Chapter 1")
                now.index.rebuild()
                now.downloaded(OLD) shouldBe emptySet()
                if (isOtherGone) data.exec("UPDATE manga SET remote_title = 'Lantern Bay' WHERE id = ?", NEW)
                val restore = KeptChapterBackup.restoring(listOf<BackupManga>(backedUp(now.manga(OLD))))
                data.exec("UPDATE manga SET user_favorite_at = 1 WHERE id = ?", OLD)
                restore.restore()
                now.index.rebuild()
                now.downloaded(OLD) shouldBe if (isOtherGone) emptySet() else setOf(11L)
            }
        }

    @Test
    fun `chapters of one name get a file each, and each deletes its own`() = pinned {
        oneSeries()
        chapter(11, OLD, 1)
        now.download(11)
        chapter(12, OLD, 1)
        chapter(13, OLD, 1)
        now.download(12, 13)
        storage.names(OLD_FOLDER).toSet() shouldBe
            setOf("Chapter 1", "Chapter 1_${hashOf("/c12")}", "Chapter 1_${hashOf("/c13")}")
        restart()
        now.downloaded(OLD) shouldBe setOf(11L, 12L, 13L)
        now.deleteFromSeries(OLD, 11)
        now.deleteFromSeries(OLD, 13)
        storage.names(OLD_FOLDER) shouldBe listOf("Chapter 1_${hashOf("/c12")}")
        now.index.rebuild()
        now.downloaded(OLD) shouldBe setOf(12L)
        onStorage() shouldBe setOf(12L)
        // The source dropped the one with a file, so it is the other's now
        now.refresh(OLD, listOf(now.chapter(11)))
        now.downloaded(OLD) shouldBe setOf(11L)
        storage.names(OLD_FOLDER) shouldBe listOf("Chapter 1_$hash")
    }

    @Test
    fun `a file stays its chapter's when the source lists another of its name, or it is seen in another series`() =
        pinned {
            oneSeries()
            chapter(11, OLD, 1)
            downloaded(OLD_FOLDER, "Chapter 1")
            now.downloaded(OLD) shouldBe setOf(11L)
            chapter(12, OLD, 1)
            series(NEW, OLD_SOURCE)
            chapter(21, NEW, 1)
            restart()
            now.index.rebuild()
            now.downloaded(OLD) shouldBe setOf(11L)
            now.downloaded(NEW) shouldBe emptySet()
            onStorage() shouldBe setOf(11L)
            now.downloads.getDownloadCount(now.manga(NEW)) shouldBe 0
        }

    // One folder

    @Test
    fun `two series of one title at a source share a folder, and deleting one's downloads leaves the other's`() =
        pinned {
            oneSeries()
            series(NEW, OLD_SOURCE)
            chapter(11, OLD, 1)
            chapter(13, OLD, 3)
            chapter(21, NEW, 1)
            chapter(22, NEW, 2)
            downloaded(OLD_FOLDER, "Chapter 1", "Chapter 2", "Chapter 3")
            now.downloaded(OLD) shouldBe setOf(13L)
            now.downloaded(NEW) shouldBe setOf(22L)
            now.deleteAllFromSeries(OLD)
            now.downloaded(OLD) shouldBe emptySet()
            now.downloaded(NEW) shouldBe setOf(22L)
            storage.names(OLD_FOLDER) shouldBe listOf("Chapter 1", "Chapter 2")
        }

    @Test
    fun `titles a folder can't have fall together`() = pinned {
        oneSeries()
        series(NEW, OLD_SOURCE, title = "Ember: Peak?")
        series(3, OLD_SOURCE, title = "Ember_ Peak_")
        listOf(NEW, 3L).forEach { now.provider.getMangaDirName(now.manga(it).sourceTitle) shouldBe "Ember_ Peak_" }
    }

    @Test
    fun `at another source the same title has its own folder`() = pinned {
        oneSeries()
        series(NEW, NEW_SOURCE)
        chapter(11, OLD, 1)
        chapter(21, NEW, 1)
        downloaded(OLD_FOLDER, "Chapter 1")
        now.downloaded(OLD) shouldBe setOf(11L)
        now.downloaded(NEW) shouldBe emptySet()
    }

    @Test
    fun `plain folders are looked up like those of a storage provider`() = pinned("file") {
        oneSeries()
        (1..60).forEach { chapter(100L + it, OLD, it) }
        downloaded(OLD_FOLDER, "Chapter 7", "Chapter 60.cbz")
        now.downloaded(OLD) shouldBe setOf(107L, 160L)
        onStorage() shouldBe setOf(107L, 160L)
    }
}
