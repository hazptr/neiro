package neiro.place

import io.kotest.assertions.withClue
import io.kotest.matchers.longs.shouldBeGreaterThanOrEqual
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZone
import mihon.core.common.MangaOrdinal
import neiro.db.TestDatabase
import neiro.uploads.ChapterListFilter
import neiro.uploads.ChapterUploads
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ContentAccess
import tachiyomi.domain.manga.model.Manga
import kotlin.random.Random
import kotlin.time.Instant

class StandQueriesTest {

    private val test = TestDatabase()
    private val queries = StandQueries(test.db)

    @AfterEach
    fun close() = test.close()

    private suspend fun store(chapter: Chapter) {
        test.chapter(chapter.id, chapter.mangaId)
        test.exec(
            """
            UPDATE chapter SET user_read = ?, state_date_fetch = ?, remote_content_access = ?, remote_unlock_at = ?
            WHERE id = ?
            """,
            if (chapter.read) 1 else 0,
            chapter.dateFetch.toEpochMilliseconds(),
            chapter.contentAccess.code,
            (chapter.contentAccess as? ContentAccess.Scheduled)?.unlockAt?.toEpochMilliseconds(),
            chapter.id,
        )
    }

    private suspend fun read(chapterId: Long, mangaId: Long, at: Long) = test.exec(
        "INSERT INTO history(manga_id, chapter_id, read_at, read_duration) VALUES (?, ?, ?, 60000)",
        mangaId,
        chapterId,
        at,
    )

    @Test
    fun `no series with something new is left out, nor one where a chapter opens`() = runBlocking<Unit> {
        val random = Random(3)
        val now = 1_000L
        val since = 500L
        val manga = Manga.create().copy(favoriteAt = Instant.fromEpochMilliseconds(1))
        val series = (1L..200L).associateWith { id ->
            test.manga(id, favorite = true)
            val readTo = random.nextInt(1, 6)
            val chapters = (1..6).map { n ->
                Chapter.create().copy(
                    id = id * 10 + n,
                    mangaId = id,
                    number = MangaOrdinal("$n"),
                    sourceOrder = 10L - n,
                    read = n <= readTo,
                    dateFetch = Instant.fromEpochMilliseconds(random.nextLong(0, now)),
                    contentAccess = when (random.nextInt(4)) {
                        0 -> ContentAccess.Scheduled(Instant.fromEpochMilliseconds(random.nextLong(0, 2 * now)))
                        1 -> ContentAccess.Locked
                        else -> ContentAccess.Open
                    },
                )
            }
            chapters.forEach { store(it) }
            val _ = read(id * 10 + readTo, id, at = 400)
            StandFacts(
                manga = manga,
                listed = chapters,
                marks = listOf(ReadMark(id * 10 + readTo, 400, 60_000)),
                settings = ChapterListFilter.Settings(
                    emptySet(),
                    ChapterUploads.Mode.ALL_UPLOADS,
                    emptyList(),
                    emptySet(),
                ),
            )
        }
        val arrivals = queries.arrivals(readSince = 300, since, now)
        var found = 0
        series.forEach { (id, facts) ->
            withClue("Series $id") {
                val stand = SeriesStand.of(facts, Instant.fromEpochMilliseconds(now), TimeZone.UTC)
                arrivals[id]?.opens shouldBe stand.changesAt?.toEpochMilliseconds()
                val last = stand.newSince(Instant.fromEpochMilliseconds(since)).last ?: return@forEach
                found++
                arrivals[id]?.last.shouldNotBeNull() shouldBeGreaterThanOrEqual last.toEpochMilliseconds()
            }
        }
        (found > 20) shouldBe true
        queries.arrivals(readSince = 400, since, now) shouldBe emptyMap()
    }

    @Test
    fun `only the library's have a last arrival, and only since they are in it`() = runBlocking<Unit> {
        test.manga(1)
        test.manga(2, favorite = true)
        test.exec("UPDATE manga SET user_favorite_at = 90 WHERE id = 2")
        listOf(1L, 2L).forEach {
            store(Chapter.create().copy(id = it, mangaId = it, dateFetch = Instant.fromEpochMilliseconds(80)))
            val _ = read(it, it, at = 50)
        }
        queries.arrivals(readSince = 0, since = 10, now = 100).values.mapNotNull { it.last } shouldBe emptyList()
    }

    @Test
    fun `chapters are counted by number, however it is written`() = runBlocking<Unit> {
        val numbers = listOf(
            "5", "5.0", "5.00", "1.1", "1.10", "19a", "19.1", "19k", "19", "1.5a", "1.5", "0", "0.5", "-1", "-2", "nan",
            null, null, "100", "100i", "100.9",
        )
        test.manga(1, favorite = true)
        val chapters = numbers.mapIndexed { index, number ->
            test.chapter(index + 1L, 1)
            test.exec("UPDATE chapter SET remote_number = ? WHERE id = ?", number, index + 1L)
            Chapter.create().copy(id = index + 1L, number = number?.let(MangaOrdinal::parse))
        }
        val count = chapters.distinctBy(::numberOrId).size
        queries.unread(listOf(1, 2)) shouldBe mapOf(1L to count)
        test.exec("UPDATE chapter SET user_read = 1")
        queries.unread(listOf(1)) shouldBe emptyMap()
        test.column("SELECT ${StandQueries.readChapters("m.id")} FROM manga m") shouldBe listOf("$count")
        queries.readElsewhere(10) shouldBe listOf(1L)
        queries.numbers(listOf(6, 17)) shouldBe mapOf(6L to 19.1, 17L to -1.0)
    }
}
