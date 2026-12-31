package neiro.pins

import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.mockk.mockk
import neiro.details.sourceTitle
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
        return now.provider.findDownloadedChapterIds(now.chaptersOf(id), manga, sites.getValue(manga.source))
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
            // Android's storage has no case, the index has
            "chapter 1" to (false to true),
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
    fun `several uploads of a chapter have a file each, those of one group or none share one`() = pinned {
        oneSeries()
        chapter(11, OLD, 1, "Harbour")
        chapter(12, OLD, 1, "Lantern")
        chapter(13, OLD, 1, "Lantern")
        chapter(14, OLD, 1)
        downloaded(OLD_FOLDER, "Lantern_Chapter 1")
        now.downloaded(OLD) shouldBe setOf(12L, 13L)
        onStorage() shouldBe setOf(12L, 13L)
        downloaded(OLD_FOLDER, "Chapter 1")
        now.index.rebuild()
        now.downloaded(OLD) shouldBe setOf(12L, 13L, 14L)
    }

    @Test
    fun `same names with the url's hash are told apart, but a file without one is still everyone's`() = pinned {
        oneSeries()
        now.library.enableChapterNameHash.set(true)
        chapter(11, OLD, 1)
        chapter(12, OLD, 1)
        downloaded(OLD_FOLDER, "Chapter 1_$hash")
        now.downloaded(OLD) shouldBe setOf(11L)
        downloaded(OLD_FOLDER, "Chapter 1")
        now.index.rebuild()
        now.downloaded(OLD) shouldBe setOf(11L, 12L)
        onStorage() shouldBe setOf(11L, 12L)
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
    fun `renamed onto the name of another's file, today the file is lost to it and the other has it`() {
        renamed(listOf("Harbour_Chapter 1", "Harbour_Chapter 2")) { copy(name = "Chapter 2") } shouldBe
            (listOf("Harbour_Chapter 2", "Harbour_Chapter 2 (1)") to setOf(11L, 12L))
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
    fun `a series renamed onto another's folder today leaves its own under a name nobody finds`() = pinned {
        oneSeries()
        series(NEW, OLD_SOURCE, title = "Lantern Bay")
        chapter(11, OLD, 1)
        chapter(21, NEW, 1)
        downloaded(OLD_FOLDER, "Chapter 1")
        downloaded("/Northwind (EN)/Lantern Bay", "Chapter 5")
        now.index.awaitIndex()
        now.downloads.renameManga(now.manga(OLD), "Lantern Bay")
        data.exec("UPDATE manga SET remote_title = 'Lantern Bay' WHERE id = ?", OLD)
        storage.names("/Northwind (EN)") shouldBe listOf("Lantern Bay", "Lantern Bay (1)")
        now.index.rebuild()
        now.downloaded(OLD) shouldBe emptySet()
    }

    // One folder

    @Test
    fun `two series of one title at a source today share a folder, and deleting one's downloads takes the other's`() =
        pinned {
            oneSeries()
            series(NEW, OLD_SOURCE)
            chapter(11, OLD, 1)
            chapter(21, NEW, 1)
            chapter(22, NEW, 2)
            downloaded(OLD_FOLDER, "Chapter 1", "Chapter 2")
            now.downloaded(OLD) shouldBe setOf(11L)
            now.downloaded(NEW) shouldBe setOf(21L, 22L)
            now.deleteAllFromSeries(OLD)
            now.downloaded(NEW) shouldBe emptySet()
            storage.names("") shouldBe emptyList()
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
