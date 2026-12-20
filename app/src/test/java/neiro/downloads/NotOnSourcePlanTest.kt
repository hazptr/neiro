package neiro.downloads

import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter

class NotOnSourcePlanTest {

    private fun chapter(
        id: Long,
        number: String?,
        vararg groups: String,
        volume: String? = null,
        language: String? = null,
        name: String = "Chapter $number",
        order: Long = 0,
    ) = Chapter.create().copy(
        id = id,
        url = "/c/$id",
        name = name,
        number = number,
        volume = volume,
        language = language,
        scanlators = groups.toList(),
        sourceOrder = order,
    )

    private fun reuploads(downloaded: List<Chapter>, added: List<Chapter>) =
        NotOnSourcePlan.reuploads(downloaded, added)

    @Test
    fun `a re-upload with the same number, group and name pairs`() {
        val old = chapter(1, "12.5", "Alpha")
        val new = chapter(-1, "12.5", " alpha ")
        reuploads(listOf(old), listOf(new)) shouldBe mapOf(old to new)
    }

    @Test
    fun `another group's upload is not a re-upload`() {
        reuploads(listOf(chapter(1, "12", "Alpha")), listOf(chapter(-1, "12", "Beta"))).shouldBeEmpty()
    }

    @Test
    fun `joint credits must match as a whole`() {
        val old = chapter(1, "3", "Alpha", "Beta")
        reuploads(listOf(old), listOf(chapter(-1, "3", "Alpha"))).shouldBeEmpty()
        reuploads(listOf(old), listOf(chapter(-1, "3", "Beta", "Alpha"))).size shouldBe 1
    }

    @Test
    fun `two candidates or two old downloads are ambiguous`() {
        val old = chapter(1, "7", "Alpha")
        reuploads(listOf(old), listOf(chapter(-1, "7", "Alpha"), chapter(-2, "7", "Alpha"))).shouldBeEmpty()
        reuploads(listOf(old, chapter(2, "7", "Alpha")), listOf(chapter(-1, "7", "Alpha"))).shouldBeEmpty()
    }

    @Test
    fun `chapters without a number are never paired`() {
        reuploads(listOf(chapter(1, null, "Alpha")), listOf(chapter(-1, null, "Alpha"))).shouldBeEmpty()
        reuploads(listOf(chapter(2, Chapter.NAN, "Alpha")), listOf(chapter(-2, Chapter.NAN, "Alpha"))).shouldBeEmpty()
    }

    @Test
    fun `volume and language must match too`() {
        val old = chapter(1, "1", "Alpha", volume = "1")
        reuploads(listOf(old), listOf(chapter(-1, "1", "Alpha", volume = "2"))).shouldBeEmpty()
        val en = chapter(2, "1", "Alpha", language = "en")
        reuploads(listOf(en), listOf(chapter(-2, "1", "Alpha", language = "es"))).shouldBeEmpty()
    }

    @Test
    fun `a same-number placeholder never takes the download`() {
        val old = chapter(1, "12", "Alpha", name = "Chapter 12")
        reuploads(listOf(old), listOf(chapter(-1, "12", "Alpha", name = "Ch. 12 - removed"))).shouldBeEmpty()
        reuploads(listOf(old), listOf(chapter(-1, "12", "Alpha", name = "Part 12"))).shouldBeEmpty()
    }

    @Test
    fun `names match without chapter words, punctuation, case and leading zeros`() {
        NotOnSourcePlan.sameName("Chapter 012: Home", "Ch. 12 - home") shouldBe true
        NotOnSourcePlan.sameName("Vol.2 Ch.12.50", "Chapter 12.5") shouldBe true
        NotOnSourcePlan.sameName("Episode 3", "Ep 3") shouldBe true
        NotOnSourcePlan.sameName("Chapter 12", "Chapter 12 (removed)") shouldBe false
        NotOnSourcePlan.sameName("Chapter 2", "Part 2") shouldBe false
        NotOnSourcePlan.sameName("Chapter 2: Old title", "Chapter 2: New title") shouldBe false
    }

    @Test
    fun `a name another rename or an existing folder has drops the pair`() {
        val a = chapter(1, "1", "Alpha")
        val b = chapter(2, "2", "Alpha")
        val c = chapter(3, "3", "Alpha")
        val names = mapOf(a to "Alpha_Chapter 1", b to "Alpha_Same", c to "alpha_same")
        NotOnSourcePlan.withoutCollisions(names, emptySet()) shouldBe setOf(a)
        NotOnSourcePlan.withoutCollisions(names, setOf("ALPHA_chapter 1")).isEmpty() shouldBe true
    }

    @Test
    fun `a kept chapter takes the order of its nearest listed chapter`() {
        // Listed newest first: 5, 4, 3, 1
        val listed = listOf(
            chapter(-1, "5", order = 0),
            chapter(-1, "4", order = 1),
            chapter(-1, "3", order = 2),
            chapter(-1, "1", order = 3),
        )
        NotOnSourcePlan.keptOrder(chapter(1, "3.4", order = 9), listed) shouldBe 2
        NotOnSourcePlan.keptOrder(chapter(1, "2", order = 9), listed) shouldBe 2
        NotOnSourcePlan.keptOrder(chapter(1, "6", order = 9), listed) shouldBe 0
        NotOnSourcePlan.keptOrder(chapter(1, null, order = 9), listed) shouldBe null
        NotOnSourcePlan.keptOrder(chapter(1, "3", order = 9), listOf(chapter(-1, null))) shouldBe null
    }

    @Test
    fun `a kept chapter prefers neighbours in its own volume`() {
        val listed = listOf(
            chapter(-1, "1", volume = "2", order = 0),
            chapter(-1, "2", volume = "1", order = 1),
            chapter(-1, "1", volume = "1", order = 2),
        )
        NotOnSourcePlan.keptOrder(chapter(1, "1.5", volume = "2", order = 9), listed) shouldBe 0
        NotOnSourcePlan.keptOrder(chapter(1, "1.6", volume = "1", order = 9), listed) shouldBe 1
    }

    @Test
    fun `an unnumbered kept chapter stays under the one above it, or right above the one below`() {
        // Old order to new order: two new chapters came on top
        val orders = listOf(0L to 2L, 1L to 3L, 3L to 4L)
        NotOnSourcePlan.anchoredOrder(2, orders) shouldBe 3
        NotOnSourcePlan.anchoredOrder(1, orders) shouldBe 3
        NotOnSourcePlan.anchoredOrder(-1, orders) shouldBe 1
        NotOnSourcePlan.anchoredOrder(-1, listOf(0L to 0L)) shouldBe -1
        NotOnSourcePlan.anchoredOrder(5, emptyList()) shouldBe null
    }

    @Test
    fun `the same chapter again needs a number, the same key and name`() {
        NotOnSourcePlan.sameChapter(chapter(1, "2", "Alpha"), chapter(2, "2", "alpha", name = "Ch. 2")) shouldBe true
        NotOnSourcePlan.sameChapter(chapter(1, null, "Alpha"), chapter(2, null, "Alpha")) shouldBe false
        NotOnSourcePlan.sameChapter(chapter(1, "2", "Alpha"), chapter(2, "2", "Beta")) shouldBe false
    }
}
