package neiro.place

import io.kotest.assertions.assertSoftly
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import mihon.core.common.MangaOrdinal
import neiro.place.SeriesStand.Kind
import neiro.place.SeriesStand.Why
import neiro.uploads.ChapterListFilter
import neiro.uploads.ChapterUploads
import neiro.uploads.UploadPick
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ContentAccess
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaStatus
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

class SeriesStandTest {

    private val now = Instant.parse("2027-01-02T12:00:00Z")

    /** What decides in a series without a word said of anything. */
    private class World(
        val chapters: List<Chapter>,
        /** The chapters read in, the last one first. */
        val opened: List<Long>,
        val settings: ChapterListFilter.Settings,
        val downloaded: Set<Long>?,
        val manga: Manga,
    )

    private fun chapter(id: Long, number: String = "$id") = Chapter.create().copy(
        id = id,
        url = "/$id",
        name = "Chapter $number",
        number = MangaOrdinal.parse(number),
        sourceOrder = 1_000 - number.toDouble().times(10).toLong(),
        dateFetch = now - 100.days,
    )

    private fun read(id: Long, number: String = "$id") = chapter(id, number).copy(read = true)
    private fun locked(id: Long, number: String = "$id") =
        chapter(id, number).copy(contentAccess = ContentAccess.Locked)
    private fun Chapter.opens(at: Instant) = copy(contentAccess = ContentAccess.Scheduled(at))
    private fun Chapter.by(group: String) = copy(scanlators = listOf(group))
    private fun Chapter.at(page: Int) = copy(lastPageRead = page)

    private fun settings(
        hidden: Set<String> = emptySet(),
        mode: ChapterUploads.Mode = ChapterUploads.Mode.ONE_PER_CHAPTER,
        order: List<String> = emptyList(),
        picks: List<UploadPick> = emptyList(),
    ) = ChapterListFilter.Settings(hidden, mode, order, keptUrls = emptySet(), picks = picks)

    private fun series(
        vararg chapters: Chapter,
        opened: List<Long> = listOfNotNull(chapters.lastOrNull { it.read }?.id),
        settings: ChapterListFilter.Settings = settings(),
        downloaded: Set<Long>? = null,
        manga: Manga = Manga.create().copy(status = MangaStatus.Ongoing),
    ) = World(chapters.toList(), opened, settings, downloaded, manga)

    /** [stored] are downloaded ones while every chapter may be read. */
    private fun World.facts(stored: Set<Long> = emptySet()) = StandFacts(
        manga = manga,
        listed = chapters,
        marks = opened.map { ReadMark(it, at = 1, duration = 60_000, moved = true) },
        settings = settings,
        downloaded = downloaded ?: stored,
        onlyDownloaded = downloaded != null,
    )

    private fun World.stand(at: Instant = now, stored: Set<Long> = emptySet()) =
        SeriesStand.of(facts(stored), at, TimeZone.UTC)

    private infix fun Kind.at(chapter: Long?) = Triple(this, chapter, null as Why?)
    private infix fun Triple<Kind, Long?, Why?>.but(why: Why) = copy(third = why)

    @Test
    fun `the button reads a finished series from its beginning, any other where it stands`() {
        val chapters = arrayOf(read(1), read(2))
        series(
            *chapters,
            manga = Manga.create().copy(status = MangaStatus.PublishingFinished),
        ).stand().opens?.id shouldBe
            1
        series(*chapters, chapter(3)).stand().opens?.id shouldBe 3
        series(chapter(1), chapter(2)).stand().opens?.id shouldBe 1
    }

    @Test
    fun `where the user is, by what decides it`() {
        val completed = Manga.create().copy(status = MangaStatus.Completed)
        val onePick = listOf(UploadPick(url = "/2", number = "2"))
        val table = listOf(
            "the next one" to (series(read(1), chapter(2), chapter(3)) to (Kind.MIDDLE at 2)),
            "nothing read" to (series(chapter(1), chapter(2)) to (Kind.NOT_STARTED at 1)),
            "no chapters" to (series() to (Kind.EMPTY at null)),
            "left halfway" to (series(read(1), chapter(2).at(5), opened = listOf(2, 1)) to (Kind.MIDDLE at 2)),
            "read to its end" to (series(read(1), read(2)) to (Kind.UP_TO_DATE at 2 but Why.READ)),
            "over and read" to (series(read(1), read(2), manga = completed) to (Kind.FINISHED at 2 but Why.READ)),
            "numbers missing" to (series(read(1), chapter(5), chapter(6)) to (Kind.MIDDLE at 5)),
            "skipped ones behind" to (series(chapter(1), chapter(2), read(3), chapter(4)) to (Kind.MIDDLE at 4)),

            "locked" to (series(read(1), locked(2)) to (Kind.UP_TO_DATE at 1 but Why.LOCKED)),
            "locked, open ones behind" to
                (series(read(1), locked(2), chapter(3), chapter(4)) to (Kind.UP_TO_DATE at 1 but Why.LOCKED)),
            "locked by its name" to (
                series(read(1), chapter(2).copy(name = "\uD83D\uDD12 2"), chapter(3)) to
                    (Kind.UP_TO_DATE at 1 but Why.LOCKED)
                ),
            "over, but the rest locked" to
                (series(read(1), locked(2), manga = completed) to (Kind.UP_TO_DATE at 1 but Why.LOCKED)),
            "locked and begun" to (series(read(1), locked(2).at(3), locked(3)) to (Kind.MIDDLE at 2)),
            "locked and a page turned" to (series(read(1), locked(2), opened = listOf(2, 1)) to (Kind.MIDDLE at 2)),
            "all locked" to (series(locked(1), locked(2)) to (Kind.NOT_STARTED at 1 but Why.LOCKED)),
            "read and sold since" to
                (series(read(1), locked(2).copy(read = true), chapter(3)) to (Kind.MIDDLE at 3)),

            "another upload is open" to
                (series(read(1), locked(2).by("A"), chapter(12, "2").by("B")) to (Kind.MIDDLE at 12)),
            "the locked upload was picked" to (
                series(read(1), locked(2), chapter(12, "2").by("B"), settings = settings(picks = onePick)) to
                    (Kind.UP_TO_DATE at 1 but Why.LOCKED)
                ),
            "another upload was read" to
                (
                    series(read(1), chapter(2).by("A"), read(12, "2").by("B"), chapter(3), opened = listOf(1)) to
                        (Kind.MIDDLE at 3)
                    ),
            "the preferred group" to (
                series(
                    read(1),
                    chapter(2).by("A"),
                    chapter(12, "2").by("B"),
                    settings = settings(order = listOf("B")),
                ) to (Kind.MIDDLE at 12)
                ),
            "a hidden language" to (
                series(
                    read(1).copy(language = "en"),
                    chapter(2).copy(language = "fr"),
                    chapter(3).copy(language = "en"),
                    settings = settings(hidden = setOf("fr")),
                ) to (Kind.MIDDLE at 3)
                ),
            "every chapter hidden" to (
                series(
                    read(1).copy(language = "fr"),
                    chapter(2).copy(language = "fr"),
                    settings = settings(hidden = setOf("fr")),
                ) to (Kind.EMPTY at null)
                ),

            "only downloaded ones" to
                (series(read(1), chapter(2), chapter(3), downloaded = setOf(1, 3)) to (Kind.MIDDLE at 3)),
            "none of them downloaded" to
                (series(read(1), chapter(2), downloaded = setOf(1)) to (Kind.MIDDLE at 2 but Why.NOT_DOWNLOADED)),
            "the downloaded one behind a locked one" to (
                series(read(1), chapter(2), locked(3), chapter(4), downloaded = setOf(4)) to
                    (Kind.MIDDLE at 2 but Why.NOT_DOWNLOADED)
                ),
            "the downloaded upload" to (
                series(
                    read(1),
                    chapter(2).by("A"),
                    chapter(12, "2").by("B"),
                    settings = settings(mode = ChapterUploads.Mode.ALL_UPLOADS),
                    downloaded = setOf(12),
                ) to (Kind.MIDDLE at 12)
                ),
            "not started, one downloaded" to
                (series(chapter(1), chapter(2), downloaded = setOf(2)) to (Kind.NOT_STARTED at 2)),
            "over, nothing downloaded" to (
                series(read(1), manga = completed, downloaded = emptySet()) to
                    (Kind.FINISHED at 1 but Why.NOT_DOWNLOADED)
                ),
            "up to date, nothing downloaded" to
                (series(read(1), downloaded = emptySet()) to (Kind.UP_TO_DATE at 1 but Why.READ)),
        )
        assertSoftly {
            table.forEach { (name, row) ->
                val (world, expected) = row
                withClue(name) {
                    val stand = world.stand()
                    Triple(stand.kind, stand.chapter?.id, stand.nothing) shouldBe expected
                    val goesOn = expected.third == null && stand.kind in setOf(Kind.MIDDLE, Kind.NOT_STARTED)
                    stand.goesOn?.id shouldBe expected.second.takeIf { goesOn }
                }
            }
        }
    }

    @Test
    fun `a locked chapter that is downloaded can be read`() {
        val world = series(read(1), locked(2), locked(3))
        world.stand(stored = setOf(2)).let {
            it.goesOn?.id shouldBe 2
            it.left shouldBe 1
            it.isSold shouldBe true
        }
        StandFacts.sold(world.chapters, now).map { it.id } shouldBe listOf(2L, 3L)
    }

    @Test
    fun `it is at the page the chapter was left at, at the end of one that is read`() {
        series(read(1), chapter(2).at(7)).stand().page shouldBe 7
        series(read(1), read(2)).stand().page shouldBe SeriesStand.LAST
        series(chapter(1).at(2), opened = emptyList()).stand().page shouldBe 2
    }

    @Test
    fun `what is ahead and left ends at a locked chapter`() {
        fun ahead(vararg chapters: Chapter) = series(*chapters).let { world ->
            world.facts().ahead(now).map { it.id }.also { world.stand().left shouldBe it.size }
        }
        ahead(read(1), chapter(2), chapter(3), locked(4), chapter(5)) shouldBe listOf(2L, 3L)
        ahead(read(1), locked(2), chapter(3)) shouldBe emptyList()
        // Its start is the first one that is free
        ahead(locked(1), chapter(2), locked(3), chapter(4)) shouldBe listOf(2L)
        // Each once, in the upload that is open
        ahead(read(1), locked(2).by("A"), chapter(12, "2").by("B"), chapter(3).by("A"), chapter(13, "3.0").by("B"))
            .size shouldBe 2
        series(read(1), chapter(2), chapter(3), chapter(4), downloaded = setOf(3, 4)).stand().left shouldBe 2
    }

    @Test
    fun `a page turned in the newest free chapters doesn't lose what is locked before them`() {
        fun world(between: (Long) -> Chapter) = series(
            *(1L..250L).map {
                when (it) {
                    in 1L..3L -> read(it)
                    in 4L..247L -> between(it)
                    else -> chapter(it)
                }
            }.toTypedArray(),
            opened = listOf(248, 3),
        )
        world { locked(it) }.stand().let {
            it.chapter?.id shouldBe 3
            it.nothing shouldBe Why.LOCKED
        }
        world { chapter(it) }.stand().let {
            it.chapter?.id shouldBe 4
            it.left shouldBe 247
        }
    }

    @Test
    fun `it opens with the first upload of the next chapter, and is there from then on`() {
        val world = series(
            read(1),
            chapter(2).by("A").opens(now + 9.days),
            chapter(12, "2").by("B").opens(now + 5.days),
            chapter(3).by("A").opens(now + 2.days),
            manga = Manga.create().copy(status = MangaStatus.Ongoing, nextUpdate = LocalDate(2027, 3, 1)),
        )
        world.stand().let {
            it.nothing shouldBe Why.LOCKED
            // Not the day its source usually has one
            it.expected shouldBe LocalDate(2027, 1, 7)
            it.changesAt shouldBe now + 2.days
        }
        world.stand(now + 2.days).changesAt shouldBe now + 5.days
        world.stand(now + 5.days - 1.hours).goesOn shouldBe null
        world.stand(now + 5.days).let {
            it.goesOn?.id shouldBe 12
            it.left shouldBe 2
            it.expected shouldBe null
        }
        world.stand(now + 9.days).changesAt shouldBe null
    }

    @Test
    fun `a next chapter is expected of a series that goes on`() {
        fun expected(status: MangaStatus, vararg chapters: Chapter) = series(
            *chapters,
            manga = Manga.create().copy(status = status, nextUpdate = LocalDate(2027, 1, 5)),
        ).stand().expected
        MangaStatus.entries.filter { expected(it, read(1)) != null } shouldBe
            MangaStatus.entries.filter { it == MangaStatus.Ongoing || it == MangaStatus.Unknown }
        expected(MangaStatus.Ongoing, read(1), chapter(2)) shouldBe null
        expected(MangaStatus.Ongoing, chapter(1)) shouldBe null
    }

    @Test
    fun `new is what could be read since, by when it came or opened`() {
        fun Chapter.came(days: Int) = copy(dateFetch = now - days.days)
        val stand = series(
            read(1),
            chapter(2).came(30),
            chapter(3).came(20).opens(now - 2.days),
            chapter(4).came(3),
            // Came long before it opens, and isn't there yet
            chapter(5).came(1).opens(now + 1.days),
        ).stand()
        stand.newSince(now - 10.days) shouldBe SeriesStand.News(count = 2, older = 1, last = now - 2.days)
        stand.newSince(now - 1.days) shouldBe SeriesStand.News(count = 0, older = 3, last = null)
        stand.wasLeft(now - 30.days) shouldBe true
        stand.wasLeft(now - 31.days) shouldBe false
        // Of a series not started nothing is new
        series(chapter(1).came(1)).stand().newSince(now - 10.days).count shouldBe 0
    }

    @Test
    fun `a chapter isn't new when another upload of it could be read all along`() {
        fun Chapter.came(days: Int) = copy(dateFetch = now - days.days)
        fun world(settings: ChapterListFilter.Settings = settings(order = listOf("A"))) = series(
            read(1),
            chapter(2).by("A").came(20).opens(now - 2.days),
            chapter(12, "2").by("B").came(20),
            chapter(3).by("A").came(1),
            chapter(13, "3").by("B").came(15),
            chapter(4).by("A").came(3),
            settings = settings,
        ).stand()
        world().newSince(now - 10.days) shouldBe SeriesStand.News(count = 1, older = 2, last = now - 3.days)
        // One the user picked is waited for, and what is behind it with it
        world(settings(picks = listOf(UploadPick(url = "/2", number = "2")))).newSince(now - 10.days).count shouldBe 3
        // Left when the user stopped, though the upload that shows came later
        series(
            read(1),
            chapter(2).by("A").came(1),
            chapter(12, "2").by("B").came(20),
            settings = settings(order = listOf("A")),
        )
            .stand().wasLeft(now - 10.days) shouldBe true
    }

    @Test
    fun `a series is begun with three chapters read, whatever their uploads`() {
        series(read(1), read(11, "1.0").by("B"), read(2)).stand().hasBegun shouldBe false
        series(read(1), read(2), read(3)).stand().hasBegun shouldBe true
    }

    @Test
    fun `a picture shows only the chapter to go on with`() {
        val stand = series(read(1), read(2), chapter(3)).stand()
        (1L..4L).filter(stand::isAt) shouldBe listOf(3L)
        // Turned off again it is at the next one, whichever is read first
        val downloaded = series(read(1), read(2), chapter(3), chapter(4), downloaded = setOf(4)).stand()
        (1L..4L).filter(downloaded::isAt) shouldBe listOf(3L, 4L)
        series(read(1), read(2)).stand().isAt(2) shouldBe false
    }

    @Test
    fun `after a chapter comes that one until it is finished, then the one that follows`() {
        fun World.after(id: Long) = facts().after(id, now)?.id
        val world = series(read(1), chapter(2).at(4), chapter(3), chapter(4), locked(5), chapter(6))
        world.after(1) shouldBe 2
        world.after(2) shouldBe 2
        // Opened far ahead, which isn't where the series stands
        world.after(4) shouldBe 4
        world.stand().goesOn?.id shouldBe 2
        series(read(1), read(2), locked(3), chapter(4)).after(2) shouldBe null
        series(read(1), read(2)).after(2) shouldBe null
        series(read(1), read(2)).after(9) shouldBe null
        // Had open though it's locked
        series(read(1), locked(2)).after(2) shouldBe 2
        // Read once more
        series(read(1), read(2), read(3)).after(1) shouldBe 2
        series(read(1), read(2), read(3), chapter(4)).after(1) shouldBe 2
        series(read(1), locked(2), read(3), chapter(4)).after(1) shouldBe null
        series(read(1), locked(2).by("A"), chapter(12, "2").by("B"), read(3)).after(1) shouldBe 12
        series(read(1), read(2), locked(3)).after(1) shouldBe 2
        series(read(1), chapter(2), downloaded = emptySet()).after(1) shouldBe null
        series(read(1), chapter(2).at(4), chapter(3), downloaded = setOf(3)).after(2) shouldBe 2
    }

    @Test
    fun `near the place are a few chapters before it and more after it, with all their uploads`() {
        fun near(read: Int, count: Int = 20) = series(
            *(1L..count).map { if (it <= read) read(it) else chapter(it) }.toTypedArray(),
        ).facts().near(now).let { near -> near.chapters.map { it.id } to near.here }
        near(read = 9) shouldBe ((7L..16L).toList() to 10L)
        near(read = 0) shouldBe ((1L..7L).toList() to 1L)
        near(read = 20) shouldBe ((17L..20L).toList() to null)
        near(read = 0, count = 0) shouldBe (emptyList<Long>() to null)
        val twice = (1L..20L).map { chapter(it, "${(it + 1) / 2}") }.toTypedArray()
        series(*twice, settings = settings(mode = ChapterUploads.Mode.ALL_UPLOADS)).facts().near(now).chapters
            .map { it.id } shouldBe (1L..14L).toList()
    }

    @Test
    fun `before it is known it's guessed by the library's counts`() {
        fun guess(read: Int, total: Int, wasOpen: Boolean = true, status: MangaStatus = MangaStatus.Ongoing) =
            SeriesStand.guess(read, total, wasOpen, status)
        guess(0, 0) shouldBe Kind.EMPTY
        guess(0, 5, wasOpen = false) shouldBe Kind.NOT_STARTED
        guess(0, 5) shouldBe Kind.MIDDLE
        guess(5, 5) shouldBe Kind.UP_TO_DATE
        guess(5, 5, status = MangaStatus.PublishingFinished) shouldBe Kind.FINISHED
    }
}
