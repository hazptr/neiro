package neiro.home

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.toLocalDateTime
import mihon.core.common.MangaOrdinal
import neiro.db.TestDatabase
import neiro.library.HiddenSeries
import neiro.library.SeriesKey
import neiro.place.ReadMark
import neiro.place.SeriesStand
import neiro.place.StandFacts
import neiro.uploads.ChapterListFilter
import neiro.uploads.ChapterUploads
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ContentAccess
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaStatus
import tachiyomi.domain.manga.model.asMangaCover
import tachiyomi.domain.updates.model.UpdatesWithRelations
import java.io.File
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class HomeDataTest {

    @TempDir
    lateinit var dir: File

    private val test = TestDatabase()
    private var now = 1_000.days.inWholeMilliseconds

    /** How far the time that is waited for has come. */
    private val opening = MutableStateFlow(Instant.DISTANT_PAST)
    private fun ago(days: Int) = now - days.days.inWholeMilliseconds

    private val series = HashMap<Long, Manga>()
    private val facts = HashMap<Long, StandFacts>()
    private val hidden = MutableStateFlow(emptySet<SeriesKey>())
    private val adultSources = MutableSharedFlow<Set<Long>>(replay = 1)
    private val downloads = MutableSharedFlow<Unit>()
    private val showAdult = MutableStateFlow(false)
    private val keeping = MutableStateFlow(false)
    private val strips = HashSet<Long>()
    private val new = MutableStateFlow<List<UpdatesWithRelations>?>(null)
    private val looked = mutableListOf<Long>()
    private var unreadable: Long? = null
    private val pages by lazy { SavedPages(test.db, dir) { now } }

    private val data by lazy {
        HomeData(
            db = test.db,
            savedPages = pages,
            getManga = series::get,
            stand = { manga, now ->
                looked += manga.id
                facts[manga.id]?.let { SeriesStand.of(it, now, TimeZoneContext.System.currentTimeZone()) }
                    ?: SeriesStand(SeriesStand.Kind.EMPTY)
            },
            isPaged = { it.id !in strips },
            isHidden = {
                check(it.id != unreadable)
                SeriesKey.of(it) in hidden.value
            },
            hide = { key, hide -> hidden.value = if (hide) hidden.value + key else hidden.value - key },
            hiddenSeries = { series.values.filter { SeriesKey.of(it) in hidden.value } },
            downloads = downloads,
            adultSources = adultSources,
            showAdult = showAdult,
            keeping = keeping,
            settings = MutableStateFlow(0),
            newChapters = new,
            editedStatuses = test.edits::statuses,
            pageShape = { page -> 0.7f.takeIf { page.file != null } },
            now = { now },
            until = { at -> opening.first { it >= at } },
        )
    }

    @AfterEach
    fun close() {
        HiddenSeries.reset()
        test.close()
    }

    /** A series with ten chapters, five of them read, last [lastRead] days ago; the next one fetched [fetched] ago. */
    private suspend fun series(
        id: Long,
        lastRead: Int?,
        fetched: Int = 100,
        status: MangaStatus = MangaStatus.Ongoing,
        change: (Manga) -> Manga = { it },
    ) {
        test.manga(id, favorite = true)
        test.exec("UPDATE manga SET remote_status = ? WHERE id = ?", status.code, id)
        val chapters = (1..10).map {
            Chapter.create().copy(
                id = id * 100 + it,
                mangaId = id,
                number = MangaOrdinal.parse("$it"),
                read = it <= 5,
                dateFetch = Instant.fromEpochMilliseconds(ago(if (it > 5) fetched else 200)),
            )
        }
        chapters.forEach {
            test.chapter(it.id, id)
            test.exec(
                "UPDATE chapter SET user_read = ?, state_date_fetch = ? WHERE id = ?",
                if (it.read) 1 else 0,
                it.dateFetch.toEpochMilliseconds(),
                it.id,
            )
        }
        if (lastRead != null) {
            test.exec(
                "INSERT INTO history(manga_id, chapter_id, read_at, read_duration) VALUES (?, ?, ?, 60000)",
                id,
                id * 100 + 5,
                ago(lastRead),
            )
        }
        val marks = listOf(ReadMark(id * 100 + 5, ago(lastRead ?: 0), 60_000))
        // Nearly caught up when its chapters are new
        val listed = if (fetched < 14) chapters.take(7) else chapters
        val manga = change(
            Manga.create().copy(
                id = id,
                source = 1,
                url = "/m/$id",
                title = "Series $id",
                favoriteAt = Instant.fromEpochMilliseconds(ago(500)),
                status = status,
            ),
        )
        series[id] = manga
        facts[id] = facts(manga, listed, marks)
    }

    private fun facts(manga: Manga, chapters: List<Chapter>, marks: List<ReadMark>, downloaded: Set<Long>? = null) =
        StandFacts(
            manga = manga,
            listed = chapters,
            marks = marks,
            settings = ChapterListFilter.Settings(emptySet(), ChapterUploads.Mode.ALL_UPLOADS, emptyList(), emptySet()),
            downloaded = downloaded.orEmpty(),
            onlyDownloaded = downloaded != null,
        )

    /** Changes the chapters of the series [id], and its History to [marks]. */
    private fun chapters(id: Long, marks: List<ReadMark>? = null, change: (Chapter) -> Chapter) {
        val old = facts.getValue(id)
        facts[id] = facts(old.manga, old.listed.map(change), marks ?: old.marks)
    }

    private fun dayIn(days: Int) =
        (Instant.fromEpochMilliseconds(now) + days.days).toLocalDateTime(TimeZoneContext.System.currentTimeZone()).date

    /** A series as [series] makes it, read to its end, with its next chapter [due] days from now. */
    private suspend fun caughtUp(id: Long, lastRead: Int, due: Int, change: (Manga) -> Manga = { it }) {
        val next = dayIn(due)
        series(id, lastRead) { change(it.copy(nextUpdate = next)) }
        test.exec("UPDATE manga SET state_chapter_next_update = ? WHERE id = ?", next.toEpochDays(), id)
        chapters(id, listOf(ReadMark(id * 100 + 10, ago(lastRead), 60_000))) { it.copy(read = true) }
    }

    private suspend fun content(until: (HomeContent) -> Boolean = { it.complete }): HomeContent =
        withTimeout(10.seconds) { data.content.first { it != null && until(it) }!! }

    private fun List<HomeSeries>.ids() = map { it.mangaId }

    private suspend fun ready() {
        HiddenSeries.publish(emptySet(), emptySet())
        adultSources.emit(emptySet())
    }

    @Test
    fun `what Home goes on with is read anew while nothing follows it`() = runBlocking<Unit> {
        ready()
        series(1, lastRead = 3)
        data.next()?.mangaId shouldBe 1
        series(2, lastRead = 1)
        data.next()?.mangaId shouldBe 2
        HiddenSeries.publish(setOf(2), emptySet())
        data.next()?.mangaId shouldBe 1
    }

    @Test
    fun `without anything to go on with Home has no next`() = runBlocking<Unit> {
        ready()
        data.next() shouldBe null
        series(1, lastRead = 1)
        chapters(1) { it.copy(read = true) }
        data.next() shouldBe null
    }

    @Test
    fun `each series is in the list it belongs to, once`() = runBlocking<Unit> {
        (1L..6L).forEach { series(it, lastRead = it.toInt()) }
        series(7, lastRead = 50, fetched = 2)
        series(8, lastRead = 90)
        series(9, lastRead = 100, status = MangaStatus.Completed)
        series(10, lastRead = null)
        ready()
        val home = content()
        home.reading.ids() shouldBe listOf(1L, 2L, 7L, 3L, 4L, 5L, 6L)
        home.reading.filter { it.newCount > 0 }.map { it.mangaId to it.newCount } shouldBe listOf(7L to 2)
        home.stopped.ids() shouldBe listOf(9L, 8L, 10L)
        home.reading.first().chapterId shouldBe 106
    }

    @Test
    fun `twelve at most, by when each was read or got a chapter`() = runBlocking<Unit> {
        (1L..14L).forEach { series(it, lastRead = it.toInt() * 2) }
        series(20, lastRead = 30, fetched = 5)
        series(21, lastRead = 40, fetched = 25)
        ready()
        content().reading.ids() shouldBe listOf(1L, 2L, 20L) + (3L..11L)
    }

    @Test
    fun `out after 45 days, and then it waits`() = runBlocking<Unit> {
        series(1, lastRead = 1)
        series(2, lastRead = 44, fetched = 43)
        series(3, lastRead = 46, fetched = 46)
        ready()
        content().reading.ids() shouldBe listOf(1L, 2L)
        content().stopped.ids() shouldBe listOf(3L)
    }

    @Test
    fun `library series nothing is read of wait, without those Home may not show`() = runBlocking<Unit> {
        series(1, lastRead = 60)
        series(5, lastRead = 1)
        listOf(2L, 3L, 4L).forEach {
            series(it, lastRead = null)
            test.exec("UPDATE chapter SET user_read = 0 WHERE manga_id = ?", it)
        }
        HiddenSeries.publish(setOf(3L), setOf(3L))
        adultSources.emit(emptySet())
        hidden.value = setOf(SeriesKey(1, "/m/4"))
        val home = content()
        home.notStarted.map { it.manga.id to it.chapters } shouldBe listOf(2L to 10)
        home.stopped.single().lastNumber shouldBe 5.0
    }

    @Test
    fun `of the series with nothing read those wait whose turn it is`() = runBlocking<Unit> {
        ready()
        (1L..100L).forEach { id ->
            // Every fourth: read in another app, without chapters, read here, not read
            series(id, lastRead = if (id % 4 == 2L) 100 else null)
            if (id % 4 != 0L) test.exec("UPDATE chapter SET user_read = 0 WHERE manga_id = ?", id)
            if (id % 4 == 1L) test.exec("DELETE FROM chapter WHERE manga_id = ?", id)
            // Two uploads of one chapter, one without a number
            test.exec("UPDATE chapter SET remote_number = '1' WHERE id IN (?, ?)", id * 100 + 1, id * 100 + 2)
        }
        val today = HomeChoice.today()
        val turns = (1L..100L).filter { it % 4 == 3L }.sortedBy { HomeChoice.turn(it, today) }
        content().notStarted.map { it.manga.id to it.chapters } shouldBe
            turns.take(HomeChoice.ROW_MAX).map { it to 9 }
    }

    @Test
    fun `what was left on its first page comes after what the user is in`() = runBlocking<Unit> {
        ready()
        // The last one of the library, two others of it, and one only looked at in a source before those
        (1L..4L).forEach { id ->
            series(id, lastRead = id.toInt()) { if (id == 3L) it.copy(favoriteAt = null) else it }
            test.exec("UPDATE chapter SET user_read = 0 WHERE manga_id = ?", id)
            chapters(id, listOf(ReadMark(id * 100 + 1, ago(id.toInt()), 1_000))) { it.copy(read = false) }
        }
        content().reading.map { it.mangaId to it.chapterId } shouldBe listOf(1L to 101L, 2L to 201L, 4L to 401L)
        content().reading.none { it.isUpToDate } shouldBe true
        series(5, lastRead = 9)
        test.db.mihonChanged("chapter")
        content { it.complete && it.reading.size == 4 }.reading.ids() shouldBe listOf(5L, 1L, 2L, 4L)
    }

    @Test
    fun `an empty library is known to be empty`() = runBlocking<Unit> {
        ready()
        content() shouldBe HomeContent(complete = true)
    }

    @Test
    fun `with everything read the last one stays, until a new chapter comes`() = runBlocking<Unit> {
        listOf(1L, 2L).forEach {
            series(it, lastRead = it.toInt())
            chapters(it, listOf(ReadMark(it * 100 + 10, ago(it.toInt()), 60_000))) { chapter ->
                chapter.copy(read = true)
            }
        }
        ready()
        content().reading.single().let {
            it.mangaId shouldBe 1
            it.isUpToDate shouldBe true
            it.chapterId shouldBe 110
        }
        series(3, lastRead = 20, fetched = 2)
        test.db.mihonChanged("chapter")
        content { it.complete && it.reading.first().mangaId == 3L }.reading.single().isUpToDate shouldBe false
    }

    @Test
    fun `up to three that are caught up come last, the next due first`() = runBlocking<Unit> {
        caughtUp(1, lastRead = 0, due = 4)
        series(2, lastRead = 1)
        series(3, lastRead = 2)
        caughtUp(4, lastRead = 5, due = 1)
        caughtUp(5, lastRead = 4, due = 1)
        caughtUp(6, lastRead = 3, due = 5)
        caughtUp(7, lastRead = 3, due = 20)
        ready()
        val home = content()
        home.reading.ids() shouldBe listOf(2L, 3L, 5L, 4L, 1L)
        home.reading.map { it.isUpToDate } shouldBe listOf(false, false, true, true, true)
        home.reading.last().let {
            it.chapterId shouldBe 110
            it.expected shouldBe dayIn(4)
            it.left shouldBe 0
        }
    }

    @Test
    fun `with the next chapter locked a series is off Home until the moment it opens`() = runBlocking<Unit> {
        // Read last, and with a chapter expected soon
        caughtUp(2, lastRead = 1, due = 1)
        val opens = Instant.fromEpochMilliseconds(now) + 3.days
        chapters(2, listOf(ReadMark(205, ago(1), 60_000))) {
            when (it.id) {
                in 201L..205L -> it

                206L -> it.copy(read = false, contentAccess = ContentAccess.Scheduled(opens))

                // Those behind it are free
                else -> it.copy(read = false)
            }
        }
        ready()
        content().reading.ids() shouldBe emptyList()
        series(1, lastRead = 2)
        test.db.mihonChanged("chapter")
        content { it.complete && it.reading.isNotEmpty() }.reading.ids() shouldBe listOf(1L)
        // Nothing is written then
        val shown = async(start = CoroutineStart.UNDISPATCHED) {
            content { it.complete && it.reading.firstOrNull()?.mangaId == 2L }.reading.first()
        }
        now = opens.toEpochMilliseconds()
        opening.value = opens
        shown.await().let {
            it.chapterId shouldBe 206
            it.left shouldBe 5
            // Nobody could go on to those behind it before
            it.newCount shouldBe 5
        }
    }

    @Test
    fun `a chapter that was begun and is sold is gone on with, but said to be sold`() = runBlocking<Unit> {
        series(1, lastRead = 1)
        chapters(1) {
            if (it.id == 106L) it.copy(contentAccess = ContentAccess.Locked, lastPageRead = 3) else it
        }
        series(2, lastRead = 2)
        ready()
        content().reading.map { it.chapterId to it.isSold } shouldBe listOf(106L to true, 206L to false)
    }

    @Test
    fun `a chapter that opens in a series Home doesn't look into brings it back`() = runBlocking<Unit> {
        series(1, lastRead = 1)
        // Read before those that count, with something new since
        series(2, lastRead = 50)
        val opens = Instant.fromEpochMilliseconds(now) + 1.days
        chapters(2) {
            when {
                it.id == 206L -> it.copy(contentAccess = ContentAccess.Scheduled(opens))
                else -> it
            }
        }
        test.exec(
            "UPDATE chapter SET remote_content_access = 3, remote_unlock_at = ? WHERE id = 206",
            opens.toEpochMilliseconds(),
        )
        ready()
        content().reading.ids() shouldBe listOf(1L)
        val shown = async(start = CoroutineStart.UNDISPATCHED) { content { it.complete && it.reading.size == 2 } }
        now = opens.toEpochMilliseconds()
        opening.value = opens
        shown.await().reading.ids() shouldBe listOf(1L, 2L)
    }

    @Test
    fun `caught-up ones take no place from what can be read`() = runBlocking<Unit> {
        (1L..11L).forEach { series(it, lastRead = it.toInt()) }
        (20L..22L).forEach { caughtUp(it, lastRead = 1, due = (it - 19).toInt()) }
        ready()
        content().reading.ids() shouldBe (1L..11L) + 20L
        series(12, lastRead = 12)
        test.db.mihonChanged("chapter")
        content { it.complete && it.reading.any { series -> series.mangaId == 12L } }.reading.ids() shouldBe
            (1L..12L).toList()
    }

    @Test
    fun `caught-up ones Home may not show stay off it`() = runBlocking<Unit> {
        series(1, lastRead = 1)
        caughtUp(2, lastRead = 2, due = 1)
        caughtUp(3, lastRead = 2, due = 1)
        caughtUp(4, lastRead = 2, due = 1) { it.copy(genre = listOf("Smut")) }
        caughtUp(5, lastRead = 2, due = 2)
        HiddenSeries.publish(setOf(2L), setOf(2L))
        hidden.value = setOf(SeriesKey(1, "/m/3"))
        adultSources.emit(emptySet())
        content().reading.ids() shouldBe listOf(1L, 5L)
    }

    @Test
    fun `with nothing to read the last one read comes before the others that wait`() = runBlocking<Unit> {
        caughtUp(1, lastRead = 1, due = 5)
        caughtUp(2, lastRead = 2, due = 1)
        ready()
        content().reading.ids() shouldBe listOf(1L, 2L)
    }

    @Test
    fun `a large library is looked into no further than a small one`() = runBlocking<Unit> {
        (1L..200L).forEach { caughtUp(it, lastRead = 30, due = 1) }
        // Unread chapters its own lists hide or not: only looking tells
        facts.clear()
        ready()
        content().reading shouldBe emptyList()
        looked.distinct().size shouldBe looked.size
        (looked.size <= 80) shouldBe true
    }

    @Test
    fun `the line says what is left, and after a break when it was read`() = runBlocking<Unit> {
        listOf(1L to 13, 2L to 20).forEach { (id, lastRead) ->
            series(id, lastRead)
            // Five minutes each
            chapters(id, (5 downTo 1).map { ReadMark(id * 100 + it, ago(lastRead), 300_000) }) { it }
        }
        ready()
        val (first, second) = content().reading
        first.left shouldBe 5
        first.minutes shouldBe 5
        first.away shouldBe null
        second.left shouldBe 5
        second.minutes shouldBe null
        second.away shouldBe Away(2, Away.Unit.WEEKS)
    }

    @Test
    fun `nothing shows before the locks and the 18+ sources are known`() = runBlocking<Unit> {
        series(1, lastRead = 1)
        withTimeoutOrNull(300.milliseconds) { content() } shouldBe null
        HiddenSeries.publish(emptySet(), emptySet())
        withTimeoutOrNull(300.milliseconds) { content() } shouldBe null
        adultSources.emit(emptySet())
        content().reading.ids() shouldBe listOf(1L)
    }

    @Test
    fun `series of locked views stay off every list`() = runBlocking<Unit> {
        series(1, lastRead = 1)
        series(2, lastRead = 2)
        series(3, lastRead = 20, fetched = 2)
        series(4, lastRead = 90)
        HiddenSeries.publish(hidden = setOf(1, 3, 4), locked = setOf(1, 3, 4))
        adultSources.emit(emptySet())
        val home = content()
        home.reading.ids() shouldBe listOf(2L)
        home.stopped.ids() shouldBe emptyList()
    }

    @Test
    fun `18+ series stay off until the setting is on`() = runBlocking<Unit> {
        series(1, lastRead = 1) { it.copy(source = 7) }
        series(2, lastRead = 2) { it.copy(genre = listOf("Smut")) }
        series(3, lastRead = 3)
        HiddenSeries.publish(emptySet(), emptySet())
        adultSources.emit(setOf(7))
        content().reading.ids() shouldBe listOf(3L)
        showAdult.value = true
        content { it.reading.size == 3 }.reading.ids() shouldBe listOf(1L, 2L, 3L)
    }

    @Test
    fun `a hidden series is listed to be brought back, unless its view is locked`() = runBlocking<Unit> {
        series(1, lastRead = 1)
        series(2, lastRead = 2)
        ready()
        content().reading.ids() shouldBe listOf(1L, 2L)
        data.setHidden(SeriesKey.of(series.getValue(1)), hidden = true)
        content { it.reading.size == 1 }.reading.ids() shouldBe listOf(2L)
        data.hidden.first().map { it.id } shouldBe listOf(1L)
        HiddenSeries.publish(hidden = setOf(1), locked = setOf(1))
        data.hidden.first() shouldBe emptyList()
        HiddenSeries.publish(emptySet(), emptySet())
        data.setHidden(SeriesKey.of(series.getValue(1)), hidden = false)
        content { it.reading.size == 2 }.reading.ids() shouldBe listOf(1L, 2L)
    }

    @Test
    fun `a picture shows with its chapter only`() = runBlocking<Unit> {
        series(1, lastRead = 1)
        series(2, lastRead = 2)
        suspend fun keep(id: Long, chapter: Long) = pages.save(
            SavedPage(id, chapter, 0.4, 0, null, PageCrop.FULL, pages.newFile(id), now),
        ) { it.write(1) }
        // The chapter to go on with, and one that is finished
        keep(1, 106)
        keep(2, 205)
        ready()
        val (first, second) = content().reading
        first.share shouldBe 0.4
        first.pageShape shouldBe 0.7f
        second.page shouldBe null
        second.pageShape shouldBe null
        second.share shouldBe null
    }

    @Test
    fun `a series read as a strip has its place, without the picture`() = runBlocking<Unit> {
        series(1, lastRead = 1)
        strips += 1L
        pages.save(SavedPage(1, 106, 0.4, 0, null, PageCrop.FULL, pages.newFile(1), now)) { it.write(1) }
        ready()
        val series = content().reading.single()
        series.share shouldBe 0.4
        series.page!!.file shouldBe null
    }

    @Test
    fun `a picture of another page of its chapter doesn't show`() = runBlocking<Unit> {
        series(1, lastRead = 1)
        pages.save(SavedPage(1, 106, 0.4, 3, null, PageCrop.FULL, pages.newFile(1), now)) { it.write(1) }
        chapters(1) { if (it.id == 106L) it.copy(lastPageRead = 6) else it }
        ready()
        content().reading.single().page shouldBe null
        content().reading.single().share shouldBe null
        SavedPage(1, 106, 0.4, 6, null, PageCrop.FULL, pages.newFile(1), now)
            .isOf(facts.getValue(1).listed.single { it.id == 106L }) shouldBe true
    }

    @Test
    fun `Home waits for the page the reader is keeping, but not for long`() = runBlocking<Unit> {
        series(1, lastRead = 1)
        keeping.value = true
        ready()
        withTimeoutOrNull(100.milliseconds) { content() } shouldBe null
        content().reading.ids() shouldBe listOf(1L)
    }

    @Test
    fun `with Downloaded only on it goes on with a downloaded chapter, as downloads come and go`() = runBlocking<Unit> {
        series(1, lastRead = 1)
        val (manga, chapters, marks) = facts.getValue(1).let { Triple(it.manga, it.listed, it.marks) }
        facts[1] = facts(manga, chapters, marks, downloaded = emptySet())
        ready()
        content().reading.single().let {
            it.isMissing shouldBe true
            it.isUpToDate shouldBe false
            it.chapterId shouldBe 106
        }
        facts[1] = facts(manga, chapters, marks, downloaded = setOf(101, 108, 109))
        downloads.emit(Unit)
        content { it.complete && it.reading.single().chapterId == 108L }.reading.single().isMissing shouldBe false
    }

    private fun update(series: Long, chapter: Int) = UpdatesWithRelations(
        mangaId = series,
        mangaTitle = "Series $series",
        chapterId = series * 100 + chapter,
        chapterName = "",
        scanlator = null,
        chapterUrl = "",
        read = false,
        bookmark = false,
        lastPageRead = 0,
        sourceId = 1,
        dateFetch = Instant.fromEpochMilliseconds(now),
        coverData = Manga.create().asMangaCover(),
    )

    private suspend fun alsoNew(until: (List<NewSeries>) -> Boolean = { true }): List<NewSeries> =
        withTimeout(10.seconds) { data.alsoNew.first { it != null && until(it) }!! }

    @Test
    fun `also new is what New has of series that aren't being read, six at most`() = runBlocking<Unit> {
        series(1, lastRead = 1)
        (2L..9L).forEach { series(it, lastRead = 90) }
        test.exec("UPDATE chapter SET remote_number = CAST(id % 100 AS TEXT)")
        new.value = listOf(update(1, 7), update(2, 7), update(3, 8), update(2, 6), update(2, 5)) +
            (4L..9L).map { update(it, 6) }
        ready()
        val shown = alsoNew()
        shown.map { it.mangaId } shouldBe listOf(2L, 3L, 4L, 5L, 6L, 7L)
        shown.first().let {
            it.count shouldBe 3
            it.chapterId shouldBe 205
            it.numbers shouldBe 5.0..7.0
        }
        shown[1].numbers shouldBe 8.0..8.0
        new.value = listOf(update(1, 7))
        alsoNew { it.isEmpty() } shouldBe emptyList()
    }

    @Test
    fun `also new has no series Home may not show`() = runBlocking<Unit> {
        series(5, lastRead = 1)
        (1L..3L).forEach { series(it, lastRead = 90) }
        series(4, lastRead = 90) { it.copy(genre = listOf("Smut")) }
        new.value = (1L..4L).map { update(it, 6) }
        hidden.value = setOf(SeriesKey(1, "/m/1"))
        HiddenSeries.publish(setOf(2L), setOf(2L))
        adultSources.emit(emptySet())
        alsoNew().map { it.mangaId } shouldBe listOf(3L)
        showAdult.value = true
        alsoNew { it.size == 2 }.map { it.mangaId } shouldBe listOf(3L, 4L)
    }

    @Test
    fun `also new is empty when it can't be read`() = runBlocking<Unit> {
        series(1, lastRead = 1)
        series(2, lastRead = 90)
        ready()
        content()
        unreadable = 2
        new.value = listOf(update(2, 6))
        alsoNew() shouldBe emptyList()
    }

    @Test
    fun `without numbers the oldest new chapter is the first to read`() {
        val series = NewSeries.of(listOf(update(1, 7), update(1, 6)), mapOf(107L to 7.0))
        series.chapterId shouldBe 106
        series.numbers shouldBe null
    }
}
