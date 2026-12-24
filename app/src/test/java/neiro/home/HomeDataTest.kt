package neiro.home

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import neiro.db.TestDatabase
import neiro.library.HiddenSeries
import neiro.series.SeriesKey
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaStatus
import java.io.File
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class HomeDataTest {

    @TempDir
    lateinit var dir: File

    private val test = TestDatabase()
    private val now = 1_000.days.inWholeMilliseconds
    private fun ago(days: Int) = now - days.days.inWholeMilliseconds

    private val series = HashMap<Long, Manga>()
    private val places = HashMap<Long, Place>()
    private val hidden = MutableStateFlow(emptySet<SeriesKey>())
    private val adultSources = MutableSharedFlow<Set<Long>>(replay = 1)
    private val showAdult = MutableStateFlow(false)
    private val keeping = MutableStateFlow(false)
    private val strips = HashSet<Long>()
    private val pages by lazy { SavedPages(test.db, dir) { now } }

    private val data by lazy {
        HomeData(
            db = test.db,
            savedPages = pages,
            getManga = series::get,
            place = { places[it.id] ?: Place() },
            isPaged = { it.id !in strips },
            isHidden = { SeriesKey.of(it) in hidden.value },
            hide = { key, hide -> hidden.value = if (hide) hidden.value + key else hidden.value - key },
            hiddenSeries = { series.values.filter { SeriesKey.of(it) in hidden.value } },
            adultSources = adultSources,
            showAdult = showAdult,
            keeping = keeping,
            readingMode = MutableStateFlow(0),
            now = { now },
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
                number = "$it",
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
        places[id] = Place.of(listed, listed, marks)
        series[id] = change(
            Manga.create().copy(
                id = id,
                source = 1,
                url = "/m/$id",
                title = "Series $id",
                favoriteAt = Instant.fromEpochMilliseconds(ago(500)),
                status = status,
            ),
        )
    }

    private suspend fun content(until: (HomeContent) -> Boolean = { it.complete }): HomeContent =
        withTimeout(10.seconds) { data.content.first { it != null && until(it) }!! }

    private fun List<HomeSeries>.ids() = map { it.mangaId }

    private suspend fun ready() {
        HiddenSeries.publish(emptySet(), emptySet())
        adultSources.emit(emptySet())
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
        home.reading.filter { it.isNew }.ids() shouldBe listOf(7L)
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
    fun `an empty library is known to be empty`() = runBlocking<Unit> {
        ready()
        content() shouldBe HomeContent(complete = true)
    }

    @Test
    fun `with everything read the last one stays, until a new chapter comes`() = runBlocking<Unit> {
        listOf(1L, 2L).forEach {
            series(it, lastRead = it.toInt())
            places[it] = Place(anchor = Chapter.create().copy(id = it * 100 + 10, number = "10"))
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
        second.page shouldBe null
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
        val place = places.getValue(1)
        places[1] = place.copy(next = place.next!!.copy(lastPageRead = 6))
        ready()
        content().reading.single().page shouldBe null
        content().reading.single().share shouldBe null
        SavedPage(1, 106, 0.4, 6, null, PageCrop.FULL, pages.newFile(1), now).isOf(places.getValue(1).next!!) shouldBe
            true
    }

    @Test
    fun `Home waits for the page the reader is keeping, but not for long`() = runBlocking<Unit> {
        series(1, lastRead = 1)
        keeping.value = true
        ready()
        withTimeoutOrNull(100.milliseconds) { content() } shouldBe null
        content().reading.ids() shouldBe listOf(1L)
    }
}
