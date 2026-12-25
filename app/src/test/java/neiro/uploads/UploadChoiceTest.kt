package neiro.uploads

import eu.kanade.tachiyomi.data.backup.models.BackupManga
import io.kotest.matchers.ints.shouldBeLessThan
import io.kotest.matchers.shouldBe
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.protobuf.ProtoBuf
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ContentAccess
import kotlin.system.measureTimeMillis
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

class UploadChoiceTest {

    private val now = Instant.fromEpochMilliseconds(1_800_000_000_000)

    private fun chapter(
        id: Long,
        number: Double?,
        vararg groups: String,
        name: String = "",
        volume: String? = null,
        language: String? = null,
        read: Boolean = false,
        page: Int = 0,
        bookmark: Boolean = false,
        access: ContentAccess = ContentAccess.Open,
    ) = Chapter.create().copy(
        id = id,
        url = "/c/$id",
        name = name,
        number = number?.toString(),
        volume = volume,
        language = language,
        scanlators = groups.toList(),
        sourceOrder = id,
        read = read,
        lastPageRead = page,
        bookmark = bookmark,
        contentAccess = access,
    )

    private fun cells(vararg chapters: Chapter) = SameChapter.cells(chapters.toList()).map { cell ->
        cell.map { it.id }
    }

    private fun shown(
        chapters: List<Chapter>,
        order: List<String> = emptyList(),
        picks: List<UploadPick> = emptyList(),
        keepId: Long? = null,
        kept: Set<Long> = emptySet(),
        downloaded: Set<Long> = emptySet(),
        language: String = "en",
    ) = UploadChoice(order, picks, keepId, { it.id in kept }, { downloaded }, language, now)
        .of(SameChapter.cells(chapters) { it.id in kept }).map { it.shown.id }

    // Which uploads are one chapter

    @Test
    fun `uploads of one number are one chapter, those without a number each their own`() {
        cells(
            chapter(1, 2.0, "A"),
            chapter(2, 2.0, "B"),
            chapter(3, 1.0, "A"),
            chapter(4, null, "A"),
            chapter(5, null, "B"),
        ) shouldBe listOf(listOf(3L), listOf(1L, 2L), listOf(4L), listOf(5L))
    }

    @Test
    fun `half numbers are their own chapter`() {
        cells(chapter(1, 10.0, "A"), chapter(2, 10.5, "B")) shouldBe listOf(listOf(1L), listOf(2L))
    }

    @Test
    fun `a volume only one side names doesn't split, two volumes do`() {
        cells(chapter(1, 1.0, "A", volume = "1"), chapter(2, 1.0, "B")) shouldBe listOf(listOf(1L, 2L))
        cells(
            chapter(1, 1.0, "A", volume = "1"),
            chapter(2, 1.0, "B", volume = "2"),
            chapter(3, 1.0, "C"),
        ) shouldBe listOf(listOf(1L), listOf(2L), listOf(3L))
    }

    @Test
    fun `where a group starts over in each volume, an upload without a volume stays by itself`() {
        cells(
            chapter(1, 1.0, "A", volume = "1"),
            chapter(2, 1.0, "A", volume = "2"),
            chapter(3, 2.0, "A", volume = "1"),
            chapter(4, 2.0, "B"),
        ) shouldBe listOf(listOf(1L), listOf(2L), listOf(3L), listOf(4L))
    }

    @Test
    fun `a wrong number, another part or an extra stays apart`() {
        cells(
            chapter(1, 12.0, "A", name = "Chapter 12"),
            chapter(2, 12.0, "B", name = "Chapter 112"),
        ) shouldBe listOf(listOf(1L), listOf(2L))
        cells(
            chapter(1, 12.0, "A", name = "Chapter 12 Part 1"),
            chapter(2, 12.0, "B", name = "Chapter 12 part II"),
            chapter(3, 12.0, "C", name = "Ch. 12 (1/2)"),
        ) shouldBe listOf(listOf(1L, 3L), listOf(2L))
        cells(
            chapter(1, 3.0, "A", name = "Chapter 3"),
            chapter(2, 3.0, "B", name = "Extra 3"),
        ) shouldBe listOf(listOf(1L), listOf(2L))
    }

    @Test
    fun `a group with the number twice keeps every row, another language of it doesn't count`() {
        cells(chapter(1, 1.0, "A"), chapter(2, 1.0, "A"), chapter(3, 1.0, "B")).size shouldBe 3
        cells(
            chapter(1, 1.0, "A", language = "en"),
            chapter(2, 1.0, "A", language = "es"),
        ) shouldBe listOf(listOf(1L, 2L))
        // Its old download isn't a second upload
        SameChapter.cells(listOf(chapter(1, 1.0, "A"), chapter(2, 1.0, "A"))) { it.id == 1L }.size shouldBe 1
    }

    @Test
    fun `a group's new upload of a chapter folds, whoever else has that`() {
        val first = listOf(chapter(1, 5.0, "A"), chapter(2, 5.0, "B"))
        // Without other names nothing says that they are two chapters
        val others = (13L..24L).map { chapter(it, 6.0, "G$it") }
        val twice = listOf(chapter(11, 6.0, "A"), chapter(12, 6.0, "A"))
        cells(*(first + twice + others).toTypedArray()).map { it.size } shouldBe listOf(2, 14)
    }

    @Test
    fun `a group's two chapters with one number don't take the others apart`() {
        cells(
            chapter(1, 5.0, "A"),
            chapter(2, 6.0, "A", name = "The gull"),
            chapter(3, 6.0, "A", name = "Fog"),
            chapter(4, 6.0, "B"),
            chapter(5, 6.0, "C"),
        ) shouldBe listOf(listOf(1L), listOf(2L), listOf(3L), listOf(4L, 5L))
    }

    @Test
    fun `numbers that start over are other chapters`() {
        cells(
            chapter(1, 1.0, "A"),
            chapter(2, 1.0, "A"),
            chapter(3, 2.0, "A"),
            chapter(4, 2.0, "A"),
        ).size shouldBe 4
    }

    // Which one shows

    @Test
    fun `the group with the most chapters by default`() {
        val chapters = listOf(
            chapter(1, 1.0, "A"),
            chapter(2, 1.0, "B"),
            chapter(3, 2.0, "B"),
            chapter(4, 3.0, "A"),
            chapter(5, 3.0, "B"),
        )
        shown(chapters) shouldBe listOf(2L, 3L, 5L)
        // A tie: the site's order
        shown(chapters.take(2)) shouldBe listOf(1L)
    }

    @Test
    fun `the preferred order before that, a joint upload by its best group, none can be ranked`() {
        val chapters = listOf(
            chapter(1, 1.0, "C"),
            chapter(2, 1.0, "A", "B"),
            chapter(3, 1.0, "B"),
            chapter(4, 1.0),
        )
        shown(chapters, listOf(" a ", "b")) shouldBe listOf(2L)
        shown(chapters, listOf("b")) shouldBe listOf(2L)
        shown(chapters, listOf("C")) shouldBe listOf(1L)
        shown(chapters, listOf(ChapterUploads.UNKNOWN)) shouldBe listOf(4L)
    }

    @Test
    fun `reading on stays with the group being read`() {
        val chapters = listOf(
            chapter(1, 1.0, "Big"),
            chapter(2, 1.0, "Small", read = true),
            chapter(3, 2.0, "Big"),
            chapter(4, 2.0, "Small"),
            chapter(5, 3.0, "Big"),
            chapter(6, 4.0, "Big"),
            chapter(7, 4.0, "Small"),
        )
        shown(chapters) shouldBe listOf(2L, 4L, 5L, 7L)
        // Chapter 3 read from the only group that has it: Small goes on
        shown(chapters.map { if (it.id == 5L || it.id == 4L) it.copy(read = true) else it }) shouldBe
            listOf(2L, 4L, 5L, 7L)
        // Chapter 2 read from Big though Small has it: Big goes on
        shown(chapters.map { if (it.id == 3L) it.copy(read = true) else it }) shouldBe listOf(2L, 3L, 5L, 6L)
    }

    @Test
    fun `chapters before the first one read aren't affected by it`() {
        val chapters = listOf(
            chapter(1, 1.0, "Big"),
            chapter(2, 1.0, "Small"),
            chapter(3, 2.0, "Big"),
            chapter(4, 2.0, "Small", read = true),
            chapter(5, 3.0, "Big"),
        )
        shown(chapters) shouldBe listOf(1L, 4L, 5L)
    }

    @Test
    fun `a read, begun or bookmarked upload stays shown when an order is set`() {
        val order = listOf("A")
        fun two(other: Chapter) = shown(listOf(chapter(1, 1.0, "A"), other), order)
        two(chapter(2, 1.0, "B", read = true)) shouldBe listOf(2L)
        two(chapter(2, 1.0, "B", page = 4)) shouldBe listOf(2L)
        two(chapter(2, 1.0, "B", bookmark = true)) shouldBe listOf(2L)
        two(chapter(2, 1.0, "B")) shouldBe listOf(1L)
    }

    @Test
    fun `one that can be read before a locked or scheduled one`() {
        val open = chapter(2, 1.0, "B")
        listOf(ContentAccess.Locked, ContentAccess.Scheduled(now + 1.days)).forEach { access ->
            shown(listOf(chapter(1, 1.0, "A", access = access), open), listOf("A")) shouldBe listOf(2L)
        }
        shown(listOf(chapter(1, 1.0, "A", access = ContentAccess.Scheduled(now - 1.days)), open), listOf("A")) shouldBe
            listOf(1L)
    }

    @Test
    fun `listed before kept, then downloaded, then the language`() {
        val two = listOf(chapter(1, 1.0, "A", language = "es"), chapter(2, 1.0, "B", language = "en"))
        shown(two) shouldBe listOf(2L)
        shown(two, language = "es") shouldBe listOf(1L)
        shown(two, language = "fr") shouldBe listOf(1L)
        shown(two, downloaded = setOf(1L)) shouldBe listOf(1L)
        shown(two, downloaded = setOf(1L), kept = setOf(1L)) shouldBe listOf(2L)
        shown(two, listOf("A"), kept = setOf(1L)) shouldBe listOf(1L)
    }

    @Test
    fun `the language being read goes on`() {
        shown(
            listOf(
                chapter(1, 1.0, "A", language = "es", read = true),
                chapter(2, 2.0, "A", language = "es"),
                chapter(3, 2.0, "B", language = "en"),
            ),
        ) shouldBe listOf(1L, 2L)
    }

    // One pick

    @Test
    fun `a pick wins over the order and what was read, the opened chapter over all`() {
        val chapters = listOf(chapter(1, 1.0, "A", read = true), chapter(2, 1.0, "B"), chapter(3, 1.0, "C"))
        val picks = listOf(UploadPick.of(chapters[1]))
        shown(chapters, listOf("A"), picks) shouldBe listOf(2L)
        shown(chapters, listOf("A"), picks, keepId = 3) shouldBe listOf(3L)
    }

    @Test
    fun `a pick that is gone passes to the same groups' new upload, else counts for nothing`() {
        val picks = listOf(UploadPick.of(chapter(9, 1.0, "B", volume = "1")))
        val new = listOf(chapter(1, 1.0, "A"), chapter(2, 1.0, "B"))
        shown(new, listOf("A"), picks) shouldBe listOf(2L)
        shown(listOf(new[0], chapter(3, 1.0, "C")), listOf("A"), picks) shouldBe listOf(1L)
        // Not while the picked one is there, under another number
        shown(new + chapter(9, 7.0, "B"), listOf("A"), picks) shouldBe listOf(1L, 9L)
    }

    @Test
    fun `a new pick replaces the chapter's old one, automatic removes it`() {
        val a = chapter(1, 1.0, "A")
        val b = chapter(2, 1.0, "B")
        val other = UploadPick.of(chapter(5, 2.0, "A"))
        val first = UploadPicks.with(listOf(other), listOf(a, b), a)
        first shouldBe listOf(other, UploadPick.of(a))
        UploadPicks.with(first, listOf(a, b), b) shouldBe listOf(other, UploadPick.of(b))
        UploadPicks.with(first, listOf(a, b), null) shouldBe listOf(other)
        // Also the pick of an upload that has gone since
        val again = chapter(7, 1.0, "A")
        UploadPicks.with(first, listOf(again, b), null) shouldBe listOf(other)
    }

    @Test
    fun `picks survive storing, junk reads as none, and a restore keeps the series' own`() {
        val picks = listOf(
            UploadPick.of(chapter(1, 1.5, "B", "A", volume = "2", language = "pt-BR")),
            UploadPick.of(chapter(2, null)),
        )
        UploadPicks.decode(UploadPicks.encode(picks)!!) shouldBe picks
        UploadPicks.encode(emptyList()) shouldBe null
        UploadPicks.decode("junk") shouldBe emptyList()
        UploadPicks.merged(picks.take(1), picks + UploadPick()) shouldBe listOf(picks[1], picks[0])
    }

    @Test
    fun `picks travel in a series' backup, and a backup without them reads as before`() {
        val picks = listOf(UploadPick.of(chapter(1, 1.5, "B", "A", volume = "2", language = "pt-BR")))
        val backup = BackupManga(source = 1, url = "/m/1").apply { neiroUploadPicks = picks }
        fun roundTrip(of: BackupManga) =
            ProtoBuf.decodeFromByteArray<BackupManga>(ProtoBuf.encodeToByteArray(of)).neiroUploadPicks
        roundTrip(backup) shouldBe picks
        roundTrip(BackupManga(source = 1, url = "/m/1")) shouldBe emptyList()
    }

    @Test
    fun `a chapter's pick is found from any of its uploads, also when it is gone`() {
        val chapters = listOf(chapter(1, 1.0, "A", page = 4), chapter(2, 1.0, "B"), chapter(3, 2.0, "A"))
        fun settings(vararg picks: Chapter) = ChapterListFilter.Settings.from(
            emptySet(),
            ChapterUploads.Mode.ONE_PER_CHAPTER,
            emptyList(),
            picks.map(UploadPick::of),
        ) { emptySet() }
        ChapterListFilter.picked(chapters, settings(), 1)?.id shouldBe null
        ChapterListFilter.picked(chapters, settings(chapters[1]), 1)?.id shouldBe 2L
        ChapterListFilter.picked(chapters, settings(chapters[1]), 2)?.id shouldBe 2L
        ChapterListFilter.picked(chapters, settings(chapters[1]), 3)?.id shouldBe null
        ChapterListFilter.picked(chapters, settings(chapter(9, 1.0, "B")), 1)?.id shouldBe 2L
    }

    // Coverage

    @Test
    fun `coverage counts chapters and says where they are and which only one group has`() {
        val chapters = listOf(
            chapter(1, 1.0, "A"),
            chapter(2, 1.0, "B"),
            chapter(3, 2.0, "A"),
            chapter(4, 3.0, "A"),
            chapter(5, 4.0, "a ", "B"),
            chapter(6, 5.0, "A"),
            chapter(7, 6.5, "B"),
            chapter(8, null, "B"),
        )
        val facts = GroupFacts.of(chapters, emptySet())
        facts.coverage shouldBe mapOf(
            "a" to GroupCoverage(listOf(0, 1, 2, 3, 4), 7),
            "b" to GroupCoverage(listOf(0, 3, 5, 6), 7),
        )
        facts.coverage.getValue("b").chapters shouldBe 4
        facts.coverage.getValue("a").runs shouldBe listOf(0f..5f / 7)
        facts.coverage.getValue("b").runs.size shouldBe 3
        chapters.filter { facts.isOnly(it.id) }.map { it.id } shouldBe listOf(3L, 4L, 5L, 6L, 7L, 8L)
    }

    @Test
    fun `together the groups have all but what is missing or hidden`() {
        val chapters = listOf(
            chapter(1, 2.0, "A"),
            chapter(2, 3.0, "A"),
            chapter(3, 3.0, "B"),
            chapter(4, 4.0, "B"),
            chapter(5, 5.5, "B"),
            chapter(6, 9.0, "A", "B"),
            chapter(7, null, "B"),
        )
        val facts = GroupFacts.of(chapters, emptySet())
        facts.together(emptySet()) shouldBe GroupFacts.Together(6, missing = "1, 6–8", hidden = "")
        // A joint upload stays while one of its groups shows
        facts.together(setOf("B")) shouldBe GroupFacts.Together(3, missing = "1, 6–8", hidden = "4, 5.5")
        facts.hidden(setOf("B")).map { it.first().id } shouldBe listOf(4L, 5L, 7L)
        facts.hidden(emptySet()) shouldBe emptyList()
        GroupFacts.credits(chapters.asSequence()) shouldBe mapOf("a" to 3, "b" to 5)
    }

    @Test
    fun `neighbours are said as a range`() {
        GroupCoverage.ranges(listOf(1, 3, 4, 7, 8, 9)) shouldBe "1, 3, 4, 7–9"
        GroupCoverage.ranges(emptyList()) shouldBe ""
    }

    // The reader

    @Test
    fun `another upload opens at the same share of the chapter`() {
        ReaderUploads.landing(page = 10, pages = 20, count = 60, own = 0) shouldBe 30
        ReaderUploads.landing(page = 5, pages = 20, count = 10, own = 0) shouldBe 2
        // The last page marks it read: only from the last page
        ReaderUploads.landing(page = 18, pages = 20, count = 4, own = 0) shouldBe 2
        ReaderUploads.landing(page = 19, pages = 20, count = 4, own = 0) shouldBe 3
        // From the start, its own place
        ReaderUploads.landing(page = 0, pages = 20, count = 30, own = 12) shouldBe 12
        ReaderUploads.landing(page = 0, pages = 0, count = 30, own = 99) shouldBe 28
        ReaderUploads.landing(page = 3, pages = 5, count = 1, own = 0) shouldBe 0
    }

    // Speed

    @Test
    fun `1,200 chapters by five groups are chosen quickly`() {
        var id = 0L
        val chapters = (1..1200).flatMap { number ->
            (1..5).map { group ->
                chapter(++id, number.toDouble(), "Group $group", name = "Vol. ${number / 10} Chapter $number: A title")
            }
        }
        val picks = chapters.filter { it.id % 50 == 0L }.map(UploadPick::of)
        fun run() = UploadChoice(listOf("Group 3"), picks, now = now).of(SameChapter.cells(chapters))
        run().size shouldBe 1200
        repeat(5) { run() }
        val choose = (1..5).minOf { measureTimeMillis { run() } }
        val cover = (1..5).minOf { measureTimeMillis { GroupFacts.of(chapters, emptySet()) } }
        println("1,200 chapters x 5 groups: choose $choose ms, coverage $cover ms")
        choose.toInt() shouldBeLessThan 500
        cover.toInt() shouldBeLessThan 500
    }
}
