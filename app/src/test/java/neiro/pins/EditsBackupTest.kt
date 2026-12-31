package neiro.pins

import eu.kanade.tachiyomi.data.backup.create.BackupOptions
import eu.kanade.tachiyomi.data.backup.create.creators.MangaBackupCreator
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.restore.restorers.MangaRestorer
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.toList
import kotlinx.datetime.TimeZoneContext
import kotlinx.serialization.protobuf.ProtoBuf
import neiro.details.Edit
import neiro.details.GoneCovers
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
import tachiyomi.domain.manga.model.MangaStatus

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
            SeriesEditBackup(data.edits, now.covers, GoneCovers(now.store)),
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
        SeriesEditBackup(data.edits, now.covers, GoneCovers(now.store)),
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
    fun `a banner of this phone or with a key in its address stays out of a backup, with the rest in it`() = pinned {
        source(OLD_SOURCE, "Northwind")
        series(OLD, OLD_SOURCE)
        val kept = listOf("https://pictures.example/wide.png", "")
        val leftOut = listOf(
            "file:///data/banner",
            "https://server.example/image?apiKey=1234",
            "https://me:pass@server.example/wide.png",
        )
        data.exec("UPDATE manga SET remote_banner = 'https://source.example/wide.png'")
        for (banner in kept + leftOut) {
            val edits = SeriesEdits(author = Edit("Me"), banner = Edit(banner))
            data.edits.change(OLD) { edits }
            withClue(banner) {
                backup().neiroEdits shouldBe (if (banner in kept) edits else edits.copy(banner = null)).encoded()
            }
        }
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

    private fun BackupManga.asKomikku(): KomikkuBackup = ProtoBuf.decodeFromByteArray(
        KomikkuBackup.serializer(),
        ProtoBuf.encodeToByteArray(BackupManga.serializer(), this),
    )

    private fun KomikkuBackup.asOurs(): BackupManga = ProtoBuf.decodeFromByteArray(
        BackupManga.serializer(),
        ProtoBuf.encodeToByteArray(KomikkuBackup.serializer(), this),
    )

    private suspend fun PinnedApp.givenTags() {
        source(OLD_SOURCE, "Northwind")
        series(OLD, OLD_SOURCE)
        data.exec(
            "UPDATE manga SET remote_author = 'A. Writer', remote_genre = '[\"Drama\",\"Slow\"]', remote_status = 1, " +
                "remote_description = 'A peak.'",
        )
    }

    @Test
    fun `edits made in Komikku or TachiyomiSY are edits here, and go back as they came`() = pinned {
        givenTags()
        data.exec("DELETE FROM neiro_series_edit")
        val given = given()
        val theirs = KomikkuBackup(
            source = OLD_SOURCE, url = "/$OLD", title = "Ember Peak", author = "A. Writer", description = "A peak.",
            genre = listOf("Drama", "Slow"), status = 1,
            customStatus = 2, customThumbnailUrl = "https://pictures.example/cover.png", customTitle = "Lamp Road",
            customArtist = "B. Painter", customAuthor = "C. Writer", customDescription = "A road.",
            customGenre = listOf("Slow", "Night", "Drama"),
        )
        restore(theirs.asOurs())
        given() shouldBe given
        now.manga(OLD).run {
            listOf(title, author, artist, description, status, genre?.toSet()) shouldBe listOf(
                "Lamp Road",
                "C. Writer",
                "B. Painter",
                "A road.",
                MangaStatus.Completed,
                setOf("Slow", "Night", "Drama"),
            )
            sourceTitle shouldBe "Ember Peak"
        }
        data.edits.cover(OLD) shouldBe Edit("https://pictures.example/cover.png")

        val back = backup().asKomikku()
        back.shown() shouldBe theirs.shown()
        back.run { listOf(title, author, description, genre, status) } shouldBe
            theirs.run { listOf(title, author, description, genre, status) }
        back.customArtist shouldBe "B. Painter"
    }

    @Test
    fun `one without edits brings none, and an odd one only what is right`() = pinned {
        givenTags()
        data.exec("DELETE FROM neiro_series_edit")
        fun theirs(change: KomikkuBackup.() -> Unit) = KomikkuBackup(
            source = OLD_SOURCE,
            url = "/$OLD",
            title = "Ember Peak",
            author = "A. Writer",
            description = "A peak.",
            genre = listOf("Drama", "Slow"),
            status = 1,
        ).apply(change).asOurs()
        restore(theirs {})
        stored() shouldBe null
        // The source's own values
        restore(
            theirs {
                customTitle = " "
                customAuthor = "A. Writer"
                customStatus = 1
            },
        )
        stored() shouldBe null
        restore(
            theirs {
                customStatus = 99
                customThumbnailUrl = "content://pictures/1"
                customAuthor = "Me"
            },
        )
        stored() shouldBe SeriesEdits(author = Edit("Me")).encoded()
    }

    @Test
    fun `Neiro's own field wins, and edits made here stay over theirs`() = pinned {
        givenTags()
        data.exec("DELETE FROM neiro_series_edit")
        restore(
            backup().also {
                it.neiroEdits = SeriesEdits(author = Edit("Ours")).encoded()
                it.customAuthor = "Theirs"
                it.customTitle = "Theirs"
            },
        )
        now.manga(OLD).run { title to author } shouldBe ("Ember Peak" to "Ours")
        restore(
            backup().also {
                it.neiroEdits = null
                it.customAuthor = "Theirs"
                it.customTitle = "Theirs"
            },
        )
        now.manga(OLD).run { title to author } shouldBe ("Theirs" to "Ours")
    }

    @Test
    fun `Komikku shows what can be edited there, the rest is only in Neiro's field`() = pinned {
        givenTags()
        val all = SeriesEdits(
            title = Edit("Lamp Road"),
            author = Edit(""),
            status = Edit(MangaStatus.Dropped),
            genre = ListEdit(own = listOf(Edit("Night")), out = setOf("slow")),
            altTitles = ListEdit(own = listOf(Edit("Other"))),
            score = Edit(85),
        )
        data.edits.change(OLD) { all }
        val backup = backup()
        backup.neiroEdits shouldBe all.encoded()
        backup.asKomikku().shown() shouldBe KomikkuBackup.Shown(
            title = "Lamp Road",
            author = "",
            artist = null,
            thumbnailUrl = null,
            description = "A peak.",
            genre = listOf("Night", "Drama"),
            status = 1,
        )
        backup.altTitles shouldBe emptyList()
        backup.score shouldBe null
        // They have no "no tags"
        data.edits.change(OLD) { SeriesEdits(genre = ListEdit(onlyMine = true)) }
        backup().run { customGenre to asKomikku().shown().genre } shouldBe (null to listOf("Drama", "Slow"))
        data.edits.change(OLD) { SeriesEdits.NONE }
        backup().asKomikku().run { shown().title } shouldBe "Ember Peak"
    }
}
