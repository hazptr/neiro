package neiro.scroll

import androidx.compose.ui.unit.dp
import io.kotest.matchers.floats.plusOrMinus
import io.kotest.matchers.floats.shouldBeGreaterThan
import io.kotest.matchers.floats.shouldBeLessThan
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import kotlin.math.abs

class ScrubTest {

    private val length = 1600f

    private fun scrub(at: Float) = Scrub(at, hold = 30f)

    private fun Scrub.go(by: Float, away: Float = 0f, place: Float? = null) =
        move(by, length, Scrub.speed(away, 64f), place)

    @Test
    fun `at the side the thumb is under the finger`() {
        val scrub = scrub(100f)
        repeat(50) { scrub.go(7f) }
        scrub.at shouldBe (450f plusOrMinus 0.01f)
        scrub.go(-450f)
        scrub.at shouldBe (0f plusOrMinus 0.01f)
    }

    @Test
    fun `at once on the thumb, by going up or down round it`() {
        Grip.of(aside = 12.dp, off = 0.dp) shouldBe Grip.FIRM
        Grip.of(aside = 24.dp, off = 8.dp) shouldBe Grip.FIRM
        Grip.of(aside = 40.dp, off = 0.dp) shouldBe Grip.LOOSE
        Grip.of(aside = 12.dp, off = 24.dp) shouldBe Grip.LOOSE
        Grip.of(aside = 64.dp, off = 28.dp) shouldBe Grip.LOOSE
        Grip.of(aside = 65.dp, off = 0.dp) shouldBe Grip.NONE
        Grip.of(aside = 12.dp, off = 29.dp) shouldBe Grip.NONE
        Grip.of(aside = (-1).dp, off = 0.dp) shouldBe Grip.NONE
    }

    @Test
    fun `further away it goes at half and then a quarter of the speed`() {
        val scrub = scrub(400f)
        scrub.go(100f, away = 63f)
        scrub.at shouldBe (500f plusOrMinus 0.01f)
        scrub.go(100f, away = 64f)
        scrub.at shouldBe (550f plusOrMinus 0.01f)
        scrub.go(-100f, away = 128f)
        scrub.at shouldBe (525f plusOrMinus 0.01f)
        scrub.go(-100f, away = 900f)
        scrub.at shouldBe (500f plusOrMinus 0.01f)
    }

    @Test
    fun `at a quarter each of 1,200 chapters has more than a pixel of the finger's way`() {
        // Track of a phone, 1600 pixels
        val chapter = length / 1200
        chapter / Scrub.speed(200f, 64f) shouldBeGreaterThan 5f
    }

    @Test
    fun `back at the side nothing jumps`() {
        val scrub = scrub(800f)
        scrub.go(400f, away = 200f)
        val before = scrub.at
        scrub.go(0f)
        scrub.at shouldBe before
        scrub.go(1f)
        abs(scrub.at - before) shouldBeLessThan 3.01f
        scrub.go(-1f)
        abs(scrub.at - before) shouldBeLessThan 3.01f
    }

    @Test
    fun `back at the side the finger and the thumb reach the ends together`() {
        for (way in listOf(300f, -300f)) {
            val down = scrub(800f).also { it.go(way, away = 200f) }
            // The finger is at 1100 or 500 then
            repeat(100) { down.go((length - 800f - way) / 100) }
            down.at shouldBe (length plusOrMinus 0.1f)
            val up = scrub(800f).also { it.go(way, away = 200f) }
            repeat(100) { up.go(-(800f + way) / 100) }
            up.at shouldBe (0f plusOrMinus 0.1f)
        }
    }

    @Test
    fun `it stays on the track, past its ends too`() {
        val scrub = scrub(1500f)
        scrub.go(500f)
        scrub.at shouldBe length
        scrub.go(-10f)
        scrub.at shouldBeLessThan length
        scrub(10f).also { it.go(-300f) }.at shouldBe 0f
    }

    @Test
    fun `a list that got shorter takes the thumb along`() {
        val scrub = scrub(1500f)
        scrub.move(-1f, 700f, 1f, null)
        scrub.at shouldBeLessThan 700.01f
        scrub.move(1f, 0f, 1f, null)
        scrub.at shouldBe 0f
    }

    @Test
    fun `it catches at the place from both sides and lets go again`() {
        for (way in listOf(1f, -1f)) {
            val scrub = scrub(500f - 20f * way)
            scrub.go(15f * way, place = 500f) shouldBe false
            scrub.go(15f * way, place = 500f) shouldBe true
            scrub.at shouldBe 500f
            // Held, not told again
            repeat(2) { scrub.go(14f * way, place = 500f) shouldBe false }
            scrub.at shouldBe 500f
            scrub.go(12f * way, place = 500f) shouldBe false
            abs(scrub.at - 500f) shouldBeGreaterThan 5f
            abs(scrub.at - 500f) shouldBeLessThan 15f
        }
    }

    @Test
    fun `it catches at a finer speed too, and one that starts there is free`() {
        scrub(490f).go(50f, away = 200f, place = 500f) shouldBe true
        val there = scrub(500f)
        there.go(10f, place = 500f) shouldBe false
        there.at shouldBe (510f plusOrMinus 0.01f)
    }

    @Test
    fun `caught, it follows a place that moves as the list is measured`() {
        val scrub = scrub(490f)
        scrub.go(20f, place = 500f) shouldBe true
        scrub.go(3f, place = 497f) shouldBe false
        scrub.at shouldBe 497f
    }

    @Test
    fun `the place is where its row comes under the bar`() {
        // The row begins 4300 down, the bar covers 300 of it
        Scrub.place(row = 4300, top = 300f, range = 16000, length = length) shouldBe (400f plusOrMinus 0.01f)
        // At the top already, and too near the end to get there
        Scrub.place(100, 300f, 16000, length) shouldBe 0f
        Scrub.place(20000, 300f, 16000, length) shouldBe length
        Scrub.place(20000, 300f, 0, length) shouldBe 0f
    }

    @Test
    fun `labels that fly by aren't felt`() {
        val ticks = Ticks()
        ticks.changed(1_000) shouldBe true
        (1..20).count { ticks.changed(1_000L + it * 16) } shouldBe 0
        ticks.changed(1_500) shouldBe true
    }

    private class Row(val start: Int, val size: Int)

    @Test
    fun `the first row is the first one that shows`() {
        val rows = listOf(Row(-60, 100), Row(40, 0), Row(40, 100), Row(140, 100))
        fun first(top: Int) = rows.indexOf(rows.firstShown(top, enough = 60, { it.start }, { it.size }))
        first(0) shouldBe 2
        first(-20) shouldBe 0
        first(40) shouldBe 2
        first(100) shouldBe 3
        first(500) shouldBe -1
        // Of a tall one a part is enough
        val tall = listOf(Row(-900, 1000), Row(100, 100))
        tall.firstShown(0, enough = 60, { it.start }, { it.size }) shouldBe tall[0]
    }
}
