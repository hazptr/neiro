package neiro.details

import eu.kanade.domain.manga.model.toSManga
import eu.kanade.tachiyomi.source.model.UpdateStrategy
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZoneContext
import neiro.db.TestDatabase
import neiro.readinglog.ReadingLog
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.data.history.HistoryRepositoryImpl
import tachiyomi.data.manga.MangaRepositoryImpl
import tachiyomi.data.updates.UpdatesRepositoryImpl
import tachiyomi.domain.manga.model.MangaRemoteUpdate
import tachiyomi.domain.manga.model.MangaStats
import tachiyomi.domain.manga.model.MangaStatus
import tachiyomi.domain.manga.model.MangaUpdate
import kotlin.time.Instant

class SeriesEditStoreTest {

    private val t = TestDatabase()
    private val edits = t.edits
    private val mangas = MangaRepositoryImpl(t.database, TimeZoneContext.System, edits)
    private val history = HistoryRepositoryImpl(t.database, ReadingLog(t.db), edits)
    private val updates = UpdatesRepositoryImpl(t.database, edits)

    @AfterEach
    fun close() = t.close()

    private suspend fun series(id: Long, title: String = "Lantern Road", favorite: Boolean = true) {
        t.manga(id, favorite = favorite)
        t.exec(
            "UPDATE manga SET remote_title = ?, remote_author = 'A. Writer', remote_genre = '[\"Drama\",\"Slow\"]', " +
                "remote_status = 1, remote_memo = CAST('{}' AS BLOB) WHERE id = ?",
            title,
            id,
        )
    }

    private suspend fun retitle(id: Long, title: String) = edits.change(id) { it.copy(title = Edit(title)) }

    private suspend fun columns(id: Long) = t.rows("SELECT * FROM manga WHERE id = $id", 32)

    @Test
    fun `every read of a library series has its edits, and Mihon's columns stay the source's`() = runBlocking<Unit> {
        series(1)
        series(2, "Granite")
        val before = columns(1)
        edits.change(1) { it.copy(title = Edit("Lamp Road"), author = Edit(""), status = Edit(MangaStatus.Completed)) }

        val shown = mangas.getMangaById(1)
        shown.title shouldBe "Lamp Road"
        shown.author shouldBe null
        shown.status shouldBe MangaStatus.Completed
        shown.genre shouldBe listOf("Drama", "Slow")
        shown.altTitles shouldBe listOf("Lantern Road")
        val other = mangas.getMangaById(2)
        other.given shouldBe null

        mangas.getMangaByIdAsFlow(1).first() shouldBe shown
        mangas.getMangaByUrlAndSourceId("/m/1", 1) shouldBe shown
        mangas.getMangaByUrlAndSourceIdAsFlow("/m/1", 1).first() shouldBe shown
        mangas.getFavorites().sortedBy { it.id } shouldBe listOf(shown, other)
        mangas.getFavoritesBySourceId(1).first().sortedBy { it.id } shouldBe listOf(shown, other)
        mangas.getLibraryManga().map { it.manga }.sortedBy { it.id } shouldBe listOf(shown, other)
        mangas.getLibraryMangaAsFlow().first().map { it.manga }.sortedBy { it.id } shouldBe listOf(shown, other)
        // As Browse lists it: the row is found by its address, and what the source sends now goes into the columns
        mangas.insertNetworkManga(listOf(shown)).single().title shouldBe "Lamp Road"
        columns(1) shouldBe before
    }

    @Test
    fun `the library is told of an edit`() = runBlocking<Unit> {
        series(1)
        val titles = Channel<String>(Channel.UNLIMITED)
        val library = launch(Dispatchers.IO) {
            mangas.getLibraryMangaAsFlow().collect { titles.send(it.single().manga.title) }
        }
        titles.receive() shouldBe "Lantern Road"
        retitle(1, "Lamp Road")
        titles.receive() shouldBe "Lamp Road"
        library.cancel()
    }

    @Test
    fun `an update refreshes the source's values under the edits`() = runBlocking<Unit> {
        series(1)
        retitle(1, "Lamp Road")
        val sent = mangas.getMangaById(1).toSManga()
        sent.title shouldBe "Lantern Road"
        sent.altTitles.shouldBeEmpty()
        sent.author shouldBe "A. Writer"

        val update = MangaRemoteUpdate(
            id = 1, title = "Lantern Road II", coverLastModified = null, author = "B. Writer", artist = null,
            description = null, genre = null, thumbnailUrl = null, altTitles = emptyList(), banner = null,
            language = "en", contentRating = null, rating = null, preferredReadingMode = null, originalLanguage = null,
            externalLinks = emptyList(), extraInfo = emptyList(), trackers = emptyMap(),
            stats = MangaStats(), status = MangaStatus.Ongoing,
            updateStrategy = UpdateStrategy.ALWAYS_UPDATE, initialized = true,
            memo = sent.memo,
        )
        mangas.updateRemote(update) shouldBe true
        val shown = mangas.getMangaById(1)
        shown.title shouldBe "Lamp Road"
        shown.sourceTitle shouldBe "Lantern Road II"
        shown.author shouldBe "B. Writer"
    }

    @Test
    fun `edits wait outside the library and go with the series' row`() = runBlocking<Unit> {
        series(1)
        retitle(1, "Lamp Road")
        mangas.update(MangaUpdate(1) { favoriteAt = null })
        mangas.getMangaById(1).title shouldBe "Lantern Road"
        edits.titles() shouldBe emptyMap()
        mangas.update(MangaUpdate(1) { favoriteAt = Instant.fromEpochSeconds(5) })
        mangas.getMangaById(1).title shouldBe "Lamp Road"
        t.exec("DELETE FROM manga WHERE id = 1")
        t.column("SELECT count(*) FROM neiro_series_edit") shouldBe listOf("0")
    }

    @Test
    fun `one step has any number of fields, and what it returns takes it back`() = runBlocking<Unit> {
        series(1)
        val typed = SeriesEdits(author = Edit("Me"))
        edits.change(1) { typed } shouldBe SeriesEdits.NONE
        val filled = typed.copy(
            artist = Edit("B. Painter", Origin.tracker(2)),
            description = Edit("A road.", Origin.tracker(7)),
            genre = ListField.Genre.add(listOf("Drama", "Slow"), typed.genre, listOf("Night"), Origin.tracker(2)),
        )
        val before = edits.change(1) { filled }
        before shouldBe typed
        edits.observe(1).first().edits shouldBe filled
        edits.observe(1).first().given.author shouldBe "A. Writer"
        edits.change(1) { before }
        edits.observe(1).first().edits shouldBe typed
        // The source's own value, and reset: nothing is left behind
        edits.change(1) { it.copy(author = Edit("A. Writer")) }
        t.column("SELECT count(*) FROM neiro_series_edit") shouldBe listOf("0")
        edits.change(99) { typed } shouldBe SeriesEdits.NONE
    }

    @Test
    fun `history and New show the user's title, and history is searched by both`() = runBlocking<Unit> {
        series(1)
        series(2, "Granite", favorite = false)
        t.exec("UPDATE manga SET user_favorite_at = 1 WHERE id = 1")
        for (id in 1L..2L) {
            t.chapter(id * 10, id)
            t.exec("UPDATE chapter SET state_date_fetch = 50, remote_date_upload = 50 WHERE id = ?", id * 10)
            t.exec(
                "INSERT INTO history(manga_id, chapter_id, read_at, read_duration) VALUES (?, ?, ?, 0)",
                id,
                id * 10,
                9 - id,
            )
        }
        retitle(1, "Lamp Street")
        suspend fun found(query: String) = history.getHistory(query).first().map { it.title }
        found("") shouldBe listOf("Lamp Street", "Granite")
        found("lamp") shouldBe listOf("Lamp Street")
        found("lantern") shouldBe listOf("Lamp Street")
        found("gran") shouldBe listOf("Granite")
        history.getLastHistory()!!.run { title to sourceTitle } shouldBe ("Lamp Street" to "Lantern Road")

        val new = updates.awaitWithRead(read = false, after = Instant.fromEpochMilliseconds(0), limit = 10)
        new.map { it.mangaTitle to it.sourceTitle } shouldBe listOf("Lamp Street" to "Lantern Road")
    }

    @Test
    fun `a duplicate is found by either title`() = runBlocking<Unit> {
        series(1)
        series(2, "Something else", favorite = false)
        retitle(1, "Lamp Street")
        suspend fun found(title: String) = mangas.getDuplicateLibraryManga(2, title).map { it.manga.title }
        found("lamp street") shouldBe listOf("Lamp Street")
        found("lantern road") shouldBe listOf("Lamp Street")
        found(" ") shouldBe emptyList()
    }

    @Test
    fun `what comes next goes by the edited status`() = runBlocking<Unit> {
        series(1)
        series(2)
        t.exec("UPDATE manga SET state_chapter_next_update = 200000")
        edits.change(1) { it.copy(status = Edit(MangaStatus.Completed)) }
        mangas.getUpcomingManga(setOf(MangaStatus.Ongoing), emptyList(), emptyList()).first().map { it.id } shouldBe
            listOf(2L)
        mangas.getUpcomingManga(setOf(MangaStatus.Completed), emptyList(), emptyList()).first().map { it.id } shouldBe
            listOf(1L)
    }

    @Test
    fun `edits that can't be read leave the source's values`() = runBlocking<Unit> {
        series(1)
        retitle(1, "Lamp Road")
        t.exec("UPDATE neiro_series_edit SET edits = 'nothing'")
        mangas.getMangaById(1).title shouldBe "Lantern Road"
        mangas.getLibraryManga().single().manga.title shouldBe "Lantern Road"
        history.getHistory("").first().shouldBeEmpty()
    }

    private suspend fun put(id: Long, text: String) {
        val _ = t.exec("INSERT INTO neiro_series_edit(manga_id, edits) VALUES (?, ?)", id, text)
    }

    private suspend fun row(id: Long) = t.column("SELECT edits FROM neiro_series_edit WHERE manga_id = $id").single()

    @Test
    fun `a change keeps what a newer version stored`() = runBlocking<Unit> {
        series(1)
        put(1, """{"title":{"value":"Mine"},"subtitle":{"value":"Newer"},"score":{"value":"8.5"}}""")
        mangas.getMangaById(1).title shouldBe "Mine"
        edits.change(1) { it.copy(author = Edit("Me")) }
        row(1) shouldBe
            """{"title":{"value":"Mine"},"subtitle":{"value":"Newer"},"score":{"value":"8.5"},"author":{"value":"Me"}}"""
        edits.change(1) { SeriesEdits.NONE } shouldBe SeriesEdits(title = Edit("Mine"), author = Edit("Me"))
        row(1) shouldBe """{"subtitle":{"value":"Newer"},"score":{"value":"8.5"}}"""
    }

    @Test
    fun `a broken row costs the others neither titles nor statuses`() = runBlocking<Unit> {
        listOf(
            """{"title":{"val""",
            "",
            "[]",
            """{"title":{"value":{"en":"A"}},"status":{"value":"done"}}""",
        ).forEachIndexed { at, text ->
            series(at + 2L)
            put(at + 2L, text)
        }
        series(1)
        edits.change(1) { it.copy(title = Edit("Mine"), status = Edit(MangaStatus.Completed)) }
        t.chapter(10, 1)
        t.exec("INSERT INTO history(manga_id, chapter_id, read_at, read_duration) VALUES (1, 10, 5, 0)")
        edits.titles() shouldBe mapOf(1L to "Mine")
        edits.statuses() shouldBe mapOf(1L to MangaStatus.Completed)
        history.getHistory("").first().map { it.title } shouldBe listOf("Mine")
        mangas.getFavorites().first { it.id == 1L }.title shouldBe "Mine"
        edits.edits().size shouldBe 5
    }

    @Test
    fun `changes at the same time all count`() = runBlocking<Unit> {
        series(1)
        (1..40).map { n ->
            async(Dispatchers.IO) {
                edits.change(1) { it.copy(genre = ListField.Genre.add(emptyList(), it.genre, listOf("Tag $n"))) }
            }
        }.awaitAll()
        edits.observe(1).first().edits.genre.own.size shouldBe 40
    }
}
