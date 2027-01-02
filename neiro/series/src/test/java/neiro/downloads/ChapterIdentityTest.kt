package neiro.downloads

import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.shouldBe
import mihon.core.common.MangaOrdinal
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter

class ChapterIdentityTest {

    private fun chapter(
        id: Long,
        number: String?,
        vararg groups: String,
        volume: String? = null,
        language: String? = null,
        name: String = "Chapter $number",
    ) = Chapter.create().copy(
        id = id,
        url = "/c/$id",
        name = name,
        number = number?.let(MangaOrdinal::parse),
        volume = volume?.let(MangaOrdinal::parse),
        language = language,
        scanlators = groups.toList(),
    )

    private fun pairs(olds: List<Chapter>, candidates: List<Chapter>) = ChapterIdentity.pairs(olds, candidates)

    @Test
    fun `the same number, group and name pair`() {
        val old = chapter(1, "12.5", "Alpha")
        val new = chapter(-1, "12.5", " alpha ")
        pairs(listOf(old), listOf(new)) shouldBe mapOf(old to new)
    }

    @Test
    fun `another group's upload is another chapter`() {
        pairs(listOf(chapter(1, "12", "Alpha")), listOf(chapter(-1, "12", "Beta"))).shouldBeEmpty()
    }

    @Test
    fun `joint credits must match as a whole, in any order`() {
        val old = chapter(1, "3", "Alpha", "Beta")
        pairs(listOf(old), listOf(chapter(-1, "3", "Alpha"))).shouldBeEmpty()
        pairs(listOf(old), listOf(chapter(-1, "3", "Beta", "Alpha"))).size shouldBe 1
    }

    @Test
    fun `no group on both sides is the same group, on one side another`() {
        pairs(listOf(chapter(1, "3")), listOf(chapter(-1, "3"))).size shouldBe 1
        pairs(listOf(chapter(1, "3")), listOf(chapter(-1, "3", "Alpha"))).shouldBeEmpty()
    }

    @Test
    fun `a language tag on one side only is the same group, two tags are not`() {
        ChapterIdentity.same(chapter(1, "1", "Alpha"), chapter(2, "1", "[en] Alpha")) shouldBe true
        ChapterIdentity.same(chapter(1, "1", "[en] Alpha"), chapter(2, "1", "[es] Alpha")) shouldBe false
    }

    @Test
    fun `two candidates or two old downloads are ambiguous`() {
        val old = chapter(1, "7", "Alpha")
        pairs(listOf(old), listOf(chapter(-1, "7", "Alpha"), chapter(-2, "7", "Alpha"))).shouldBeEmpty()
        pairs(listOf(old, chapter(2, "7", "Alpha")), listOf(chapter(-1, "7", "Alpha"))).shouldBeEmpty()
    }

    @Test
    fun `an unambiguous pair stays when another old download is ambiguous`() {
        val one = chapter(1, "1", "Alpha")
        val sevenA = chapter(2, "7", "Alpha")
        val sevenB = chapter(3, "7", "Alpha")
        val newOne = chapter(-1, "1", "Alpha")
        pairs(listOf(one, sevenA, sevenB), listOf(newOne, chapter(-7, "7", "Alpha"))) shouldBe mapOf(one to newOne)
    }

    @Test
    fun `chapters without a number are never the same`() {
        pairs(listOf(chapter(1, null, "Alpha")), listOf(chapter(-1, null, "Alpha"))).shouldBeEmpty()
        pairs(listOf(chapter(2, "nan", "Alpha")), listOf(chapter(-2, "nan", "Alpha"))).shouldBeEmpty()
    }

    @Test
    fun `the volume must match, and the language where both name one`() {
        val old = chapter(1, "1", "Alpha", volume = "1")
        pairs(listOf(old), listOf(chapter(-1, "1", "Alpha", volume = "2"))).shouldBeEmpty()
        pairs(listOf(old), listOf(chapter(-1, "1", "Alpha", volume = "01"))).size shouldBe 1
        pairs(listOf(old), listOf(chapter(-1, "1", "Alpha"))).shouldBeEmpty()
        val en = chapter(2, "1", "Alpha", language = "en")
        pairs(listOf(en), listOf(chapter(-2, "1", "Alpha", language = "es"))).shouldBeEmpty()
        pairs(listOf(en), listOf(chapter(-2, "1", "Alpha", language = "EN"))).size shouldBe 1
    }

    @Test
    fun `a source's language stands in for a chapter that names none`() {
        val old = chapter(1, "1", "Alpha")
        val new = chapter(-1, "1", "Alpha")
        ChapterIdentity.same(old, new, "en", "es") shouldBe false
        ChapterIdentity.same(old, new, "en", "en") shouldBe true
        ChapterIdentity.same(old, new, "en", null) shouldBe true
    }

    @Test
    fun `a volume in the name counts as the chapter's volume`() {
        val old = chapter(1, "1", "Alpha", name = "Vol.1 Ch.1")
        ChapterIdentity.same(old, chapter(2, "1", "Alpha", name = "Vol.2 Ch.1")) shouldBe false
        ChapterIdentity.same(old, chapter(2, "1", "Alpha", name = "Volume 01 Chapter 1")) shouldBe true
    }

    @Test
    fun `a volume on one side only is another chapter`() {
        // The old source numbers per volume, the new one straight through without volumes: only volume 2 downloaded
        val vol2ch1 = chapter(1, "1", name = "Vol. 2 Ch. 1")
        val ch1 = chapter(-1, "1", name = "Ch. 1")
        pairs(listOf(vol2ch1), listOf(ch1, chapter(-2, "2", name = "Ch. 2"))).shouldBeEmpty()
        ChapterIdentity.same(chapter(2, "1", volume = "2"), ch1) shouldBe false
        // Both per volume: the same volume pairs, another doesn't
        pairs(listOf(vol2ch1), listOf(chapter(-3, "1", volume = "2", name = "Ch. 1"))).size shouldBe 1
        pairs(listOf(vol2ch1), listOf(chapter(-4, "1", volume = "1", name = "Ch. 1"))).shouldBeEmpty()
    }

    @Test
    fun `volumes read from the volume or the name`() {
        ChapterIdentity.volumeOf(chapter(1, "1", volume = "02")) shouldBe "2"
        ChapterIdentity.volumeOf(chapter(1, "1", name = "Vol. 3 Ch. 1")) shouldBe "3"
        ChapterIdentity.volumeOf(chapter(1, "1", name = "Chapter 1")) shouldBe null
    }

    @Test
    fun `a same-number placeholder or another kind is another chapter`() {
        val old = chapter(1, "12", "Alpha", name = "Chapter 12")
        pairs(listOf(old), listOf(chapter(-1, "12", "Alpha", name = "Ch. 12 - removed"))).shouldBeEmpty()
        pairs(listOf(old), listOf(chapter(-1, "12", "Alpha", name = "Part 12"))).shouldBeEmpty()
        ChapterIdentity.same(
            chapter(1, "2", "Alpha", name = "Side Story 2: Beach"),
            chapter(2, "2", "Alpha", name = "Chapter 2"),
        ) shouldBe false
    }

    @Test
    fun `names match without chapter words, punctuation, case and leading zeros`() {
        ChapterIdentity.sameName("Chapter 012: Home", "Ch. 12 - home") shouldBe true
        ChapterIdentity.sameName("Vol.2 Ch.12.50", "Volume 2 Chapter 12.5") shouldBe true
        ChapterIdentity.same(
            chapter(1, "12.5", name = "Vol.2 Ch.12.50"),
            chapter(2, "12.5", name = "Chapter 12.5"),
        ) shouldBe
            false
        ChapterIdentity.sameName("Episode 3", "Ep 3") shouldBe true
        ChapterIdentity.sameName("Chapter 5 (Redraw)", "chapter 5  (redraw)") shouldBe true
        ChapterIdentity.sameName("Chapter 12", "Chapter 12 (removed)") shouldBe false
        ChapterIdentity.sameName("Chapter 2", "Part 2") shouldBe false
        ChapterIdentity.sameName("Chapter 2: Old title", "Chapter 2: New title") shouldBe false
        ChapterIdentity.sameName("Side Story 2: Beach", "Side Story 2 - Beach Episode") shouldBe false
        ChapterIdentity.sameName("Bonus", "Bonus Chapter") shouldBe false
    }

    @Test
    fun `the same chapter again needs a number, the same groups and name`() {
        ChapterIdentity.same(chapter(1, "2", "Alpha"), chapter(2, "2", "alpha", name = "Ch. 2")) shouldBe true
        ChapterIdentity.same(chapter(1, null, "Alpha"), chapter(2, null, "Alpha")) shouldBe false
        ChapterIdentity.same(chapter(1, "2", "Alpha"), chapter(2, "2", "Beta")) shouldBe false
        ChapterIdentity.same(chapter(1, "2", "Alpha"), chapter(2, "3", "Alpha", name = "Chapter 2")) shouldBe false
    }

    @Test
    fun `a volume in the name counts in other languages too`() {
        ChapterIdentity.same(
            chapter(1, "5", "Alpha", name = "Chapitre 5 - Tome 2"),
            chapter(2, "5", "Alpha", name = "Chapitre 5 - Tome 3"),
        ) shouldBe false
        ChapterIdentity.volumeOf(chapter(1, "5", name = "Vol. 2 Chapter 5")) shouldBe
            ChapterIdentity.volumeOf(chapter(2, "5", name = "Том 2 Глава 5"))
    }
}
