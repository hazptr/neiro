package neiro.place

import io.kotest.assertions.assertSoftly
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import mihon.core.common.MangaOrdinal
import neiro.uploads.ChapterListFilter
import neiro.uploads.ChapterUploads
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ContentAccess
import tachiyomi.domain.manga.model.Manga
import kotlin.time.Instant

class ReadOnListTest {

    private val now = Instant.parse("2027-01-02T12:00:00Z")

    private fun chapter(number: String, id: Long = number.toDouble().times(10).toLong()) = Chapter.create().copy(
        id = id,
        url = "/$id",
        name = "Chapter $number",
        number = MangaOrdinal.parse(number),
        sourceOrder = 100_000 - id,
    )

    private fun chapters(numbers: IntRange, read: Int = 0) = numbers.map { chapter("$it").copy(read = it <= read) }

    private fun Chapter.locked() = copy(contentAccess = ContentAccess.Locked)
    private fun Chapter.inVolume(volume: Int) = copy(volume = MangaOrdinal.parse("$volume"))
    private fun Chapter.by(group: String) = copy(scanlators = listOf(group))

    /** An extra without a number, right after the chapter [after]. */
    private fun extra(after: Int) = chapter("$after", id = after * 10L + 1).copy(name = "Notice", number = null)

    private fun kitsu(chapter: Double, chapters: Long = 0, volume: Double = 0.0) =
        ListSays("Kitsu", chapter, volume, chapters)

    private fun found(
        chapters: List<Chapter>,
        vararg lists: ListSays,
        wavedOff: Double? = null,
        mode: ChapterUploads.Mode = ChapterUploads.Mode.ONE_PER_CHAPTER,
        hidden: Set<String> = emptySet(),
        downloaded: Set<Long>? = null,
        opened: List<Long> = emptyList(),
    ): ReadOnList? {
        val facts = StandFacts(
            manga = Manga.create(),
            listed = chapters,
            marks = opened.map { ReadMark(it, at = 1, duration = 60_000, moved = true) },
            settings = ChapterListFilter.Settings(hidden, mode, order = emptyList(), keptUrls = emptySet()),
            downloaded = downloaded.orEmpty(),
            onlyDownloaded = downloaded != null,
        )
        return ReadOnList.of(lists.toList(), facts, wavedOff, now)
    }

    /** The tracker, and the first and last number, where it is further. */
    private fun ReadOnList?.says() = this?.let { Triple(it.tracker, it.from, it.to) }

    private fun kitsu(from: Double, to: Double) = Triple("Kitsu", from, to)

    private val series = chapters(1..49, read = 3)

    @Test
    fun `a list that is further is said, with the chapters up to it from where he is`() {
        val read = found(series, kitsu(32.0))
        read.says() shouldBe kitsu(4.0, 32.0)
        read!!.chapters.map { it.number.toString() } shouldBe (4..32).map { "$it" }
    }

    @Test
    fun `where a list is further, by what decides it`() {
        val twice = (1..40).flatMap { listOf(chapter("$it").by("A"), chapter("$it", it * 10L + 5).by("B")) }
        val table = listOf(
            "nothing read here" to (found(chapters(1..49), kitsu(32.0)) to kitsu(1.0, 32.0)),
            "one chapter" to (found(series, kitsu(4.0)) to kitsu(4.0, 4.0)),
            "as far as here" to (found(series, kitsu(3.0)) to null),
            "less far" to (found(series, kitsu(2.0)) to null),
            "nothing on the list" to (found(series, kitsu(0.0)) to null),
            "no list" to (found(series) to null),
            "skipped some, and looked into an old one again" to (
                found(
                    chapters(1..49).map { it.copy(read = it.chapterId in 1..4 || it.chapterId in 9..20) },
                    kitsu(20.0),
                    opened = listOf(40),
                ) to null
                ),
            "left halfway" to (
                found(
                    chapters(1..3, read = 3) + chapter("4").copy(lastPageRead = 5) + chapters(5..49),
                    kitsu(32.0),
                    opened = listOf(40, 30),
                ) to kitsu(4.0, 32.0)
                ),

            "nothing after it" to (found(series, kitsu(49.0)) to null),
            "further than the source" to (found(series, kitsu(60.0)) to null),
            "the one after it is locked" to
                (found(chapters(1..32, read = 3) + chapter("33").locked(), kitsu(32.0)) to null),
            "locked up to it" to (
                found(chapters(1..3, read = 3) + chapters(4..32).map { it.locked() } + chapters(33..40), kitsu(32.0)) to
                    kitsu(4.0, 32.0)
                ),
            "the one after it isn't downloaded" to (found(series, kitsu(32.0), downloaded = setOf(50)) to null),
            "the chapter isn't here" to (found(series.filter { it.chapterId != 32 }, kitsu(32.0)) to null),
            "the ones after it are in a hidden language" to (
                found(
                    chapters(1..32, read = 3) + chapters(33..49).map { it.copy(language = "fr") },
                    kitsu(32.0),
                    hidden = setOf("fr"),
                ) to null
                ),

            "waved off" to (found(series, kitsu(32.0), wavedOff = 32.0) to null),
            "less than was waved off" to (found(series, kitsu(30.0), wavedOff = 32.0) to null),
            "moved since" to (found(series, kitsu(33.0), wavedOff = 32.0) to kitsu(4.0, 33.0)),

            "the furthest of two" to
                (found(series, ListSays("AniList", 20.0), kitsu(32.0)) to kitsu(4.0, 32.0)),
            "the furthest makes no sense here" to
                (found(series, ListSays("AniList", 200.0), kitsu(32.0)) to null),

            "half a chapter comes next" to (found(series + chapter("32.5"), kitsu(32.0)) to kitsu(4.0, 32.0)),
            "read to half a chapter" to (found(series + chapter("32.5"), kitsu(32.5)) to kitsu(4.0, 32.5)),
            "only half a chapter further here" to
                (found(chapters(1..32, read = 32) + chapter("32.5") + chapter("33"), kitsu(32.0)) to null),

            "it counts volumes" to (found(series, kitsu(12.0, volume = 12.0)) to null),
            "the source counts volumes" to
                (found(chapters(1..12).map { it.inVolume(it.chapterId) }, kitsu(8.0, volume = 1.0)) to null),
            "the source has volumes too" to (
                found(series.map { it.inVolume((it.chapterId + 7) / 8) }, kitsu(32.0)) to kitsu(4.0, 32.0)
                ),
            "it has volumes too" to (found(series, kitsu(32.0, volume = 4.0)) to kitsu(4.0, 32.0)),
            "its entry is a season" to (found(chapters(1..120, read = 3), kitsu(20.0, chapters = 40)) to null),
            "its entry lacks the extras" to (found(series, kitsu(32.0, chapters = 45)) to kitsu(4.0, 32.0)),
            "the numbers start over here" to (
                found(
                    chapters(1..20, read = 20).map { it.inVolume(1) } +
                        (1..40).map { chapter("$it", 1_000L + it).inVolume(2) },
                    kitsu(32.0),
                ) to null
                ),
            "one number twice" to
                (found(series + chapter("12", 125).copy(name = "Extra 12"), kitsu(32.0)) to kitsu(4.0, 32.0)),
            "two uploads each" to (found(twice, kitsu(32.0)) to kitsu(1.0, 32.0)),
            "two uploads each, all shown" to
                (found(twice, kitsu(32.0), mode = ChapterUploads.Mode.ALL_UPLOADS) to kitsu(1.0, 32.0)),
        )
        assertSoftly {
            table.forEach { (name, row) -> withClue(name) { row.first.says() shouldBe row.second } }
        }
    }

    @Test
    fun `a chapter without a number is marked with those around it, but not at the end`() {
        val read = found(series + extra(after = 10) + extra(after = 32), kitsu(32.0))!!
        read.chapters.filter { it.number == null }.map { it.id } shouldBe listOf(101L)
    }

    private val Chapter.chapterId get() = (id / 10).toInt()
}
