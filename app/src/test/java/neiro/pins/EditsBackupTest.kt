package neiro.pins

import eu.kanade.tachiyomi.data.backup.create.BackupOptions
import eu.kanade.tachiyomi.data.backup.create.creators.MangaBackupCreator
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.restore.restorers.MangaRestorer
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.toList
import kotlinx.datetime.TimeZoneContext
import kotlinx.serialization.protobuf.ProtoBuf
import neiro.details.Edit
import neiro.details.ListEdit
import neiro.details.SeriesEditBackup
import neiro.details.SeriesEdits
import neiro.details.sourceTitle
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import tachiyomi.data.backup.RestoreRepositoryImpl
import tachiyomi.data.category.CategoryRepositoryImpl
import tachiyomi.domain.category.interactor.GetCategories
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.manga.interactor.FetchInterval

/** The user's edits in Mihon's backup of a series: beside the source's values, which are all Mihon knows. */
@ExtendWith(PinnedApp.Phone::class)
class EditsBackupTest {

    private val edits = SeriesEdits(title = Edit("Lamp Road"), genre = ListEdit(onlyMine = true), author = Edit(""))

    private suspend fun PinnedApp.backup(): BackupManga {
        val creator = MangaBackupCreator(
            now.mangas,
            now.chapters,
            CategoryRepositoryImpl(data.database),
            now.history,
            now.tracks,
            TimeZoneContext.System,
            SeriesEditBackup(data.edits, now.covers),
        )
        val made = creator(now.mangas.getFavorites(), BackupOptions()).toList().single()
        return ProtoBuf.decodeFromByteArray(
            BackupManga.serializer(),
            ProtoBuf.encodeToByteArray(BackupManga.serializer(), made),
        )
    }

    private suspend fun PinnedApp.restore(backup: BackupManga) = MangaRestorer(
        RestoreRepositoryImpl(data.database, now.mangas, now.chapters, now.tracks),
        GetCategories(CategoryRepositoryImpl(data.database)),
        FetchInterval(GetChaptersByMangaId(now.chapters)),
        now.sourceManager,
        SeriesEditBackup(data.edits, now.covers),
        TimeZoneContext.System,
    ).restore(listOf(backup), emptyList())

    private suspend fun PinnedApp.stored() = data.column("SELECT edits FROM neiro_series_edit").singleOrNull()

    private suspend fun PinnedApp.given() =
        data.rows("SELECT remote_title, remote_author, remote_genre FROM manga", 3).single()

    @Test
    fun `a backup has the source's values, and the edits come back beside them`() = pinned {
        source(OLD_SOURCE, "Northwind")
        series(OLD, OLD_SOURCE)
        data.exec("UPDATE manga SET remote_author = 'A. Writer', remote_genre = '[\"Drama\"]'")
        data.edits.change(OLD) { edits }
        val before = given()
        val backup = backup()
        backup.getMangaImpl().run { Triple(title, author, genre) } shouldBe
            Triple("Ember Peak", "A. Writer", listOf("Drama"))

        // Where it is already
        restore(backup)
        given() shouldBe before
        stored() shouldBe edits.encoded()

        // On another phone
        data.exec("DELETE FROM manga")
        stored() shouldBe null
        restore(backup)
        given() shouldBe before
        stored() shouldBe edits.encoded()
        now.mangas.getFavorites().single().run { title to sourceTitle } shouldBe ("Lamp Road" to "Ember Peak")
    }

    @Test
    fun `what was edited here stays, and a backup without edits changes none`() = pinned {
        source(OLD_SOURCE, "Northwind")
        series(OLD, OLD_SOURCE)
        data.exec("UPDATE manga SET remote_author = 'A. Writer'")
        data.edits.change(OLD) { edits }
        val backup = backup()
        data.edits.change(OLD) { SeriesEdits(title = Edit("Mine")) }
        restore(backup)
        stored() shouldBe edits.copy(title = Edit("Mine")).encoded()

        restore(backup.also { it.neiroEdits = null })
        stored() shouldBe edits.copy(title = Edit("Mine")).encoded()
        given()[0] shouldBe "Ember Peak"
    }

    @Test
    fun `what a newer version backed up comes along, unread`() = pinned {
        source(OLD_SOURCE, "Northwind")
        series(OLD, OLD_SOURCE)
        data.edits.change(OLD) { SeriesEdits(author = Edit("Me")) }
        val newer = """{"title":{"value":"Lamp Road"},"score":{"value":"8.5"},"mood":{"value":"calm"}}"""
        restore(backup().also { it.neiroEdits = newer })
        stored() shouldBe newer.dropLast(1) + ""","author":{"value":"Me"}}"""
        now.manga(OLD).run { title to author } shouldBe ("Lamp Road" to "Me")
    }

    @Test
    fun `whose the files are and the edits come back together`() {
        lateinit var backup: BackupManga
        suspend fun PinnedApp.prepare() {
            source(OLD_SOURCE, "Northwind")
            series(OLD, OLD_SOURCE)
            data.exec("UPDATE manga SET remote_author = 'A. Writer'")
            chapter(11, OLD, 1)
            chapter(12, OLD, 1)
            downloaded(OLD_FOLDER, "Chapter 1")
            now.index.rebuild()
        }
        pinned {
            prepare()
            data.edits.change(OLD) { edits }
            now.chapterFiles.give(now.manga(OLD), "Chapter 1", now.chapter(12))
            now.downloaded(OLD) shouldBe setOf(12L)
            backup = backup()
            backup.neiroFiles.map { it.name to it.chapter } shouldBe listOf("Chapter 1" to "/c12")
            backup.neiroEdits shouldBe edits.encoded()
            backup.title shouldBe "Ember Peak"
        }
        // On another phone, where the file is unclear
        pinned {
            prepare()
            now.downloaded(OLD) shouldBe emptySet()
            data.exec("DELETE FROM manga")
            restore(backup)
            restart(clearsCache = true)
            now.index.rebuild()
            val manga = now.mangas.getFavorites().single()
            manga.run { title to sourceTitle } shouldBe ("Lamp Road" to "Ember Peak")
            val files = now.downloaded(manga.id)
            now.chaptersOf(manga.id).filter { it.id in files }.map { it.url } shouldBe listOf("/c12")
            now.downloads.getDownloadCount(manga) shouldBe 1
        }
    }
}
