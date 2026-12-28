package neiro.story

import android.os.SystemClock
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import neiro.data.db.NeiroDb
import neiro.place.Place
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.repository.MangaRepository
import kotlin.time.Instant

class SeriesAheadTest {
    private val mangas = mockk<MangaRepository> {
        coEvery { getMangaById(any()) } returns Manga.create()
        coEvery { getExcludedScanlators(any()) } returns emptySet()
    }
    private val chapters = mockk<ChapterRepository> {
        coEvery { getChapterByMangaId(any(), false) } returns listOf(Chapter.create())
        coEvery { getChapterByMangaId(any(), true) } returns emptyList()
    }
    private val changes = MutableSharedFlow<Unit>()
    private val db = mockk<NeiroDb> {
        every { followed(*anyVararg()) } returns flow {
            emit(Unit)
            emitAll(changes)
        }
    }
    private val ahead = SeriesAhead(mangas, chapters, mockk { coEvery { of(any(), any(), any()) } returns Place() }, db)

    @BeforeEach
    fun clock() {
        mockkStatic(SystemClock::class)
        every { SystemClock.elapsedRealtime() } returns 5000
    }

    @AfterEach
    fun reset() = unmockkStatic(SystemClock::class)

    @Test
    fun `what the finger's press read is there for everyone who asks`(): Unit = runBlocking {
        ahead.pressed(1)
        delay(200)
        coVerify(exactly = 1) { chapters.getChapterByMangaId(1, false) }
        val read = ahead.of(1).shouldNotBeNull()
        read.shown shouldHaveSize 1
        ahead.of(1).shouldNotBeNull()
        coVerify(exactly = 1) { chapters.getChapterByMangaId(any(), any()) }
    }

    @Test
    fun `a finger that scrolls reads nothing`(): Unit = runBlocking {
        ahead.pressed(1)
        ahead.moved()
        delay(100)
        coVerify(exactly = 0) { mangas.getMangaById(any()) }
    }

    @Test
    fun `hidden groups are only in all of them`(): Unit = runBlocking {
        coEvery { mangas.getExcludedScanlators(1) } returns setOf("Larkspur")
        val read = ahead.of(1).shouldNotBeNull()
        read.shown.shouldBeEmpty()
        read.all shouldHaveSize 1
        Unit
    }

    @Test
    fun `a page in the library starts with it and goes on once something changes`() = runTest {
        coEvery { mangas.getMangaById(1) } returns Manga.create().copy(favoriteAt = Instant.fromEpochSeconds(1))
        ahead.of(1)
        val starts = async(UnconfinedTestDispatcher(testScheduler)) { ahead.first(1).toList() }
        advanceTimeBy(1000)
        starts.isCompleted shouldBe false
        changes.emit(Unit)
        starts.await().single().second shouldHaveSize 1
    }

    @Test
    fun `one that isn't in the library doesn't`(): Unit = runBlocking {
        ahead.of(1)
        ahead.first(1).toList().shouldBeEmpty()
    }

    @Test
    fun `it is read again later, and a series that is gone stops nothing`(): Unit = runBlocking {
        ahead.of(1).shouldNotBeNull()
        ahead.justRead(1).shouldNotBeNull()
        every { SystemClock.elapsedRealtime() } returns 9000
        ahead.justRead(1).shouldBeNull()
        coEvery { mangas.getMangaById(1) } throws NullPointerException()
        ahead.of(1).shouldBeNull()
    }
}
