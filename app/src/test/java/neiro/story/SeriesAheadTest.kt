package neiro.story

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import neiro.data.db.NeiroDb
import neiro.place.SeriesStand
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.repository.MangaRepository
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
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
    private val listeners = mutableListOf<() -> Unit>()
    private val db = mockk<NeiroDb> {
        every { onMihonChange(*anyVararg(), listener = capture(listeners)) } returns AutoCloseable {}
    }
    private val ahead =
        SeriesAhead(
            mangas,
            chapters,
            mockk {
                coEvery { of(any(), any(), any(), any()) } returns
                    SeriesStand(SeriesStand.Kind.EMPTY)
            },
            db,
        )

    @Test
    fun `what the finger's press read is there for everyone who asks`(): Unit = runBlocking {
        ahead.anew(1).shouldNotBeNull()
        coVerify(exactly = 1) { chapters.getChapterByMangaId(1, false) }
        val read = ahead.of(1).shouldNotBeNull()
        read.shown shouldHaveSize 1
        ahead.of(1).shouldNotBeNull()
        coVerify(exactly = 1) { chapters.getChapterByMangaId(any(), any()) }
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
    fun `a page in the library starts with it and goes on once something changes`(): Unit = runBlocking {
        coEvery { mangas.getMangaById(1) } returns Manga.create().copy(favoriteAt = Instant.fromEpochSeconds(1))
        ahead.of(1)
        val starts = async { ahead.first(1).toList() }
        delay(200)
        starts.isCompleted shouldBe false
        listeners.single()()
        starts.await().single().second shouldHaveSize 1
    }

    @Test
    fun `a change makes it be read again, also one that comes while it is read`(): Unit = runBlocking {
        ahead.of(1).shouldNotBeNull()
        listeners.single()()
        ahead.justRead(1).shouldBeNull()
        ahead.of(1).shouldNotBeNull()
        coVerify(exactly = 2) { chapters.getChapterByMangaId(1, false) }
        listeners.last()()
        coEvery { mangas.getMangaById(1) } coAnswers {
            listeners.last()()
            Manga.create()
        }
        ahead.of(1).shouldNotBeNull()
        ahead.justRead(1).shouldBeNull()
    }

    @Test
    fun `one that isn't in the library doesn't`(): Unit = runBlocking {
        ahead.of(1)
        ahead.first(1).toList().shouldBeEmpty()
    }

    @Test
    fun `it is over after a while, and a series that is gone stops nothing`(): Unit = runBlocking {
        ahead.freshTime = 200.milliseconds
        ahead.of(1).shouldNotBeNull()
        ahead.justRead(1).shouldNotBeNull()
        withTimeout(5.seconds) { while (ahead.justRead(1) != null) delay(10) }
        coEvery { mangas.getMangaById(1) } throws NullPointerException()
        ahead.of(1).shouldBeNull()
    }
}
