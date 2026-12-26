package neiro.story

import io.kotest.matchers.ints.shouldBeAtLeast
import io.kotest.matchers.ints.shouldBeAtMost
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class HeaderPlanTest {

    private val plain = HeaderRoom(cover = 198, banner = null, gap = 8)
    private val banner = HeaderRoom(cover = 198, banner = 16..48, gap = 8)

    @Test
    fun `parts go beside the cover in order while they fit`() {
        // Title, author and status take 100
        besideCover(plain.height, used = 100, parts = listOf(22, 52, 26)) shouldBe listOf(true, true, false)
        besideCover(banner.height, used = 100, parts = listOf(22, 52, 26)) shouldBe listOf(true, false, false)
    }

    @Test
    fun `a small part goes beside after a larger one that did not`() {
        besideCover(room = 198, used = 100, parts = listOf(120, 26, 90, 26, 26, 26)) shouldBe
            listOf(false, true, false, true, true, false)
    }

    @Test
    fun `nothing known, nothing beside`() {
        besideCover(plain.height, used = 77, parts = emptyList()) shouldBe emptyList()
    }

    @Test
    fun `a part that is too wide never goes beside`() {
        besideCover(room = 198, used = 10, parts = listOf(null, 26, null)) shouldBe listOf(false, true, false)
    }

    @Test
    fun `a part may fill the room to its last pixel`() {
        besideCover(room = 100, used = 40, parts = listOf(60, 1)) shouldBe listOf(true, false)
    }

    @Test
    fun `names over the room leave none`() {
        besideCover(room = 142, used = 240, parts = listOf(1, 22)) shouldBe listOf(false, false)
    }

    @Test
    fun `whatever is known, what is beside never goes past the cover`() {
        val heights = listOf(null, 5, 22, 26, 48, 52, 98, 150)
        for (room in listOf(plain, banner)) {
            for (names in 20..room.height step 7) {
                for (a in heights) {
                    for (b in heights) {
                        for (c in heights) {
                            for (d in heights) {
                                val parts = listOf(a, b, c, d)
                                val fits = besideCover(room.height, names, parts)
                                val used = names + parts.filterIndexed { i, _ -> fits[i] }.sumOf { it ?: 999 }
                                used shouldBeAtMost room.height
                                room.top(used) + used shouldBeAtMost 198
                                room.top(used) shouldBeAtLeast if (room === banner) room.under(used) + 8 else 0
                                // No room left that a part could have had
                                parts.zip(fits).forEach { (height, isBeside) ->
                                    if (height != null && !isBeside) height shouldBeAtLeast room.height - used + 1
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `names stand in the middle of the cover, under the banner's foot with one`() {
        plain.top(98) shouldBe 50
        plain.top(198) shouldBe 0
        banner.under(98) shouldBe 48
        banner.top(98) shouldBe 78
        banner.top(142) shouldBe 56
    }

    @Test
    fun `the banner gives way to names that need more, and they end level with the cover`() {
        banner.under(157) shouldBe 33
        banner.top(157) + 157 shouldBe 198
        banner.under(174) shouldBe 16
        banner.foot(174) shouldBe 198
    }

    @Test
    fun `names larger than the cover push what is under it down`() {
        banner.under(260) shouldBe 16
        banner.top(260) shouldBe 24
        banner.foot(260) shouldBe 284
        plain.top(260) shouldBe 0
        plain.foot(260) shouldBe 260
        plain.foot(90) shouldBe 198
    }

    private val sizes = TitleSizes(floor = 15f, least = 22.5f, normal = 30f, largest = 44f)

    private fun TitleSizes.upTo(limit: Float, words: Float = limit, grows: Boolean = true) =
        fit(grows, hasWords = { it <= words }) { it <= limit && it <= words }

    @Test
    fun `a title grows into its room by whole steps`() {
        sizes.upTo(100f) shouldBe 44f
        sizes.upTo(36.5f) shouldBe 36f
        sizes.upTo(30f) shouldBe 30f
        sizes.upTo(100f, grows = false) shouldBe 30f
    }

    @Test
    fun `a title shrinks to its room`() {
        sizes.upTo(29.9f) shouldBe 29.5f
        sizes.upTo(22.5f) shouldBe 22.5f
        // Too long at any size: it is cut
        sizes.upTo(10f, words = 100f) shouldBe 22.5f
    }

    @Test
    fun `a word goes under the least size before it is broken`() {
        sizes.upTo(20.5f) shouldBe 20f
        // None is small enough for it: broken, not tiny
        sizes.upTo(9f) shouldBe 22.5f
    }

    @Test
    fun `sizes without a span stay`() {
        TitleSizes(floor = 16.5f, least = 16.5f, normal = 22f, largest = 22f).upTo(100f) shouldBe 22f
        TitleSizes(floor = 16.5f, least = 16.5f, normal = 22f, largest = 22f).upTo(5f) shouldBe 16.5f
    }
}
