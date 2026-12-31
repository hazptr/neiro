package neiro.pins

import eu.kanade.domain.chapter.model.toSChapter
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.mockk
import mihon.domain.source.interactor.UpdateMangaFromRemote
import neiro.details.sourceTitle
import neiro.downloads.DownloadIndex
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith

/** An update that brings a series another title and other chapters at once, with "update titles" on. */
@ExtendWith(PinnedApp.Phone::class)
class RetitledBySourceTest {

    /** Of three chapters the first two are downloaded. */
    private suspend fun PinnedApp.prepare() {
        source(OLD_SOURCE, "Northwind")
        series(OLD, OLD_SOURCE)
        chapter(11, OLD, 1)
        chapter(12, OLD, 2)
        chapter(13, OLD, 3)
        now.library.updateMangaTitles.set(true)
        now.download(11)
        now.download(12)
    }

    /** The source calls [OLD] [title] now, and lists the chapters [ids]. */
    private suspend fun PinnedApp.update(title: String, vararg ids: Long, downloads: DownloadManager = now.downloads) {
        val manga = now.manga(OLD)
        val site = sites.getValue(OLD_SOURCE)
        val listed = ids.map { now.chapter(it).toSChapter() }
        coEvery { site.getMangaUpdate(any(), any(), any(), any()) } answers {
            val its = SManga.create()
            its.url = manga.url
            its.title = title
            SMangaUpdate(its, listed)
        }
        val update = UpdateMangaFromRemote(
            sourceManager = now.sourceManager,
            chapterRepository = now.chapters,
            mangaRepository = now.mangas,
            syncChaptersWithSource = now.sync,
            coverCache = now.covers,
            libraryPreferences = now.library,
            downloadManager = downloads,
            previewHooks = mockk(relaxed = true),
        )
        val _ = update(site, manga, updateDetails = true, updateChapters = true).getOrThrow()
    }

    @Test
    fun `a downloaded chapter it drops stays in the list`() = pinned {
        prepare()
        update("Tideway", 11, 13)
        storage.names("/Northwind (EN)") shouldBe listOf("Tideway")
        now.index.rebuild()
        now.chaptersOf(OLD).map { it.id }.sorted() shouldBe listOf(11L, 12L, 13L)
        now.downloaded(OLD) shouldBe setOf(11L, 12L)
    }

    @Test
    fun `its new chapters are downloaded to the folder of the new title`() = pinned {
        prepare()
        // As the library update has it all along
        val before = now.manga(OLD)
        update("Tideway", 11, 12, 13)
        now.downloads.downloadChapters(before, listOf(now.chapter(13)), autoStart = false)
        now.downloads.queueState.value.single().manga.sourceTitle shouldBe "Tideway"
    }

    private val tideway = "/Northwind (EN)/Tideway"

    /** [OLD] gets the title of another series, whose folder nothing has looked at yet, by [update]. */
    private fun ontoAnothers(isOtherInLibrary: Boolean = true, update: suspend PinnedApp.() -> Unit) = pinned {
        prepare()
        series(NEW, OLD_SOURCE, title = "Tideway", isInLibrary = isOtherInLibrary)
        chapter(21, NEW, 1)
        downloaded(tideway, "Chapter 1")
        update()
        now.downloaded(NEW) shouldBe setOf(21L)
        now.downloaded(OLD) shouldBe setOf(11L, 12L)
        storage.names(tideway).toSet() shouldBe setOf("Chapter 1", "Chapter 1_${hashOf("/c11")}", "Chapter 2")
        now.deleteFromSeries(OLD, 11)
        storage.names(tideway).toSet() shouldBe setOf("Chapter 1", "Chapter 2")
    }

    /** The app's downloads, with [before] coming between the saved title and the files. */
    private fun PinnedApp.renamingAfter(before: suspend () -> Unit) = mockk<DownloadManager> {
        coEvery { renameManga(any(), any()) } coAnswers {
            before()
            now.downloads.renameManga(firstArg(), secondArg())
        }
    }

    @Test
    fun `another series of its new title keeps its files`() {
        ontoAnothers { update("Tideway", 11, 12, 13) }
        ontoAnothers { now.sourceMigrates(listOf(OLD), OLD_SOURCE, "/new", title = "Tideway") }
        // A look in the background comes between the title and the files
        ontoAnothers {
            val downloads = renamingAfter {
                now.index.rebuild()
                val _ = now.chapterFiles.lookAtAll()
            }
            update("Tideway", 11, 12, 13, downloads = downloads)
        }
    }

    @Test
    fun `another one that isn't in the library keeps its files too`() {
        ontoAnothers(isOtherInLibrary = false) { update("Tideway", 11, 12, 13) }
        ontoAnothers(isOtherInLibrary = false) {
            data.exec("UPDATE manga SET user_favorite_at = NULL WHERE id = ?", OLD)
            update("Tideway", 11, 12, 13)
        }
    }

    @Test
    fun `another one keeps its files when its folder can't be listed before the title is saved`() = ontoAnothers {
        // The download cache knows the file, and the look at it is still to come
        now.index.rebuild()
        val _ = now.chapterFiles.lookAtAll()
        now.provider.neiroIndex.change(
            DownloadIndex.folderKey("Northwind (EN)", "Tideway"),
            remove = listOf("Chapter 1"),
        )
        storage.failList[tideway] = 0
        update("Tideway", 11, 12, 13, downloads = renamingAfter { storage.failList.clear() })
    }
}
