package neiro.uploads

import io.kotest.matchers.shouldBe
import mihon.core.common.MangaOrdinal
import neiro.uploads.ChapterListFilter.Settings
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter

class ChapterListFilterTest {

    private fun chapter(id: Long, number: Double, language: String, group: String, url: String = "/c/$id") =
        Chapter.create().copy(
            id = id,
            number = MangaOrdinal.parse(number.toString()),
            language = language,
            scanlators = listOf(group),
            url = url,
            sourceOrder = id,
        )

    private val chapters = listOf(
        chapter(1, 1.0, "en", "A"),
        chapter(2, 1.0, "en", "B"),
        chapter(3, 1.0, "ja", "C"),
        chapter(4, 2.0, "en", "B"),
    )

    private fun settings(
        hidden: Set<String> = emptySet(),
        mode: ChapterUploads.Mode = ChapterUploads.Mode.ALL_UPLOADS,
        order: List<String> = emptyList(),
        kept: Set<String> = emptySet(),
        picks: List<UploadPick> = emptyList(),
    ) = Settings.from(hidden, mode, order, picks) { kept }

    private fun List<Chapter>.ids() = map { it.id }

    @Test
    fun `no settings keep every chapter and filter nothing`() {
        val none = settings()
        none.filters shouldBe false
        ChapterListFilter.apply(chapters, none) { it } shouldBe chapters
    }

    @Test
    fun `hidden languages drop their chapters, but not the one being opened`() {
        val noJapanese = settings(hidden = setOf("ja"))
        noJapanese.filters shouldBe true
        ChapterListFilter.apply(chapters, noJapanese) { it }.ids() shouldBe listOf(1L, 2L, 4L)
        ChapterListFilter.apply(chapters, noJapanese, keepId = 3) { it }.ids() shouldBe listOf(1L, 2L, 3L, 4L)
    }

    @Test
    fun `hidden languages hide chapters in either mode, also where no number has copies`() {
        settings(hidden = setOf("ja")).hidesAny(hasCopies = false) shouldBe true
        val one = settings(mode = ChapterUploads.Mode.ONE_PER_CHAPTER)
        one.copy(hiddenLanguages = setOf("ja")).hidesAny(hasCopies = false) shouldBe true
        one.hidesAny(hasCopies = false) shouldBe false
        one.hidesAny(hasCopies = true) shouldBe true
    }

    @Test
    fun `One per chapter keeps the preferred group's upload, after the language filter`() {
        val one = settings(mode = ChapterUploads.Mode.ONE_PER_CHAPTER, order = listOf("B"))
        ChapterListFilter.apply(chapters, one) { it }.ids() shouldBe listOf(2L, 4L)
        val listed = ChapterListFilter.list(chapters, one)
        listed.hidden shouldBe setOf(1L, 3L)
        listed.others(2).ids().toSet() shouldBe setOf(1L, 3L)
        listed.others(4) shouldBe emptyList()
        val preferJapanese =
            settings(hidden = setOf("en"), mode = ChapterUploads.Mode.ONE_PER_CHAPTER, order = listOf("B"))
        ChapterListFilter.apply(chapters, preferJapanese) { it }.ids() shouldBe listOf(3L)
    }

    @Test
    fun `a kept row loses its number to one still on the source`() {
        val keptFirst = settings(mode = ChapterUploads.Mode.ONE_PER_CHAPTER, kept = setOf("/c/1"))
        ChapterListFilter.apply(chapters.take(2), keptFirst) { it }.ids() shouldBe listOf(2L)
    }

    @Test
    fun `kept rows are read only for One per chapter`() {
        var reads = 0
        Settings.from(emptySet(), ChapterUploads.Mode.ALL_UPLOADS, emptyList()) { setOf("/c/1").also { reads++ } }
            .keptUrls shouldBe emptySet()
        reads shouldBe 0
    }

    @Test
    fun `counts are of chapters, read when any upload is`() {
        val some = chapters.map { if (it.id == 3L) it.copy(read = true, bookmark = true) else it }
        ChapterListFilter.counts(some, settings()) shouldBe ChapterCounts(4, 1, 1)
        val one = settings(mode = ChapterUploads.Mode.ONE_PER_CHAPTER)
        ChapterListFilter.counts(some, one) shouldBe ChapterCounts(2, 1, 1)
        ChapterListFilter.counts(some, one.copy(hiddenLanguages = setOf("ja"))) shouldBe ChapterCounts(2, 0, 0)
    }

    @Test
    fun `All uploads ignores picks but still knows a chapter's other uploads`() {
        val all = settings(picks = listOf(UploadPick.of(chapters[1])))
        all.picks shouldBe emptyList()
        ChapterListFilter.list(chapters, all).hidden shouldBe emptySet()
        ChapterListFilter.others(chapters, all, 1).ids().toSet() shouldBe setOf(2L, 3L)
        ChapterListFilter.others(chapters, all, 4) shouldBe emptyList()
        // A hidden language isn't offered
        ChapterListFilter.others(chapters, settings(hidden = setOf("ja")), 1).ids() shouldBe listOf(2L)
    }

    @Test
    fun `a pick is shown, and the chapter being opened before it`() {
        val picked = settings(
            mode = ChapterUploads.Mode.ONE_PER_CHAPTER,
            order = listOf("B"),
            picks = listOf(UploadPick.of(chapters[2])),
        )
        ChapterListFilter.apply(chapters, picked) { it }.ids() shouldBe listOf(3L, 4L)
        ChapterListFilter.apply(chapters, picked, keepId = 1) { it }.ids() shouldBe listOf(1L, 4L)
    }

    @Test
    fun `a settings change makes unequal settings, so the series state changes with it`() {
        (settings() == settings()) shouldBe true
        (settings() == settings(hidden = setOf("ja"))) shouldBe false
        (settings() == settings(mode = ChapterUploads.Mode.ONE_PER_CHAPTER)) shouldBe false
        (settings(order = listOf("A")) == settings(order = listOf("B"))) shouldBe false
    }

    @Test
    fun `unread migrated rows, still to match, don't count`() {
        val all = listOf(
            chapter(1, 1.0, "en", "A", url = "/new/1"),
            chapter(2, 2.0, "en", "A", url = "/new/2"),
            chapter(12, 2.0, "en", "B", url = "/old/2"),
            chapter(13, 1.0, "en", "B", url = "/old/1").copy(read = true),
            chapter(14, 40.5, "en", "B", url = "/old/40.5"),
            chapter(15, 3.0, "en", "B", url = "/gone/3"),
        )
        // Not on source, as /gone/3 is: always counted. The side story 40.5 isn't, though nothing listed has its number
        val settings = settings().copy(unmatched = setOf("/old/2", "/old/1", "/old/40.5"))
        ChapterListFilter.counted(all, settings).ids() shouldBe listOf(1L, 2L, 13L, 15L)
        ChapterListFilter.counts(all, settings) shouldBe ChapterCounts(total = 4, read = 1, bookmarked = 0)
        ChapterListFilter.counted(all, settings()).size shouldBe 6
    }

    @Test
    fun `with its language hidden the last read chapter alone doesn't make a series up to date`() {
        val all = List(3) { chapter(it + 1L, it + 1.0, "en", "A").copy(read = it == 0) }
        val hidden = settings(hidden = setOf("en"))
        ChapterListFilter.readThrough(all, hidden, keepId = 1) { false } shouldBe emptyList()
        // One that is halfway can still be gone on with
        ChapterListFilter.readThrough(all, hidden, keepId = 2) { false } shouldBe listOf(all[1])
        val more = all + chapter(4, 4.0, "fr", "A")
        ChapterListFilter.readThrough(more, hidden, keepId = 1) { false } shouldBe listOf(more[0], more[3])
    }
}
