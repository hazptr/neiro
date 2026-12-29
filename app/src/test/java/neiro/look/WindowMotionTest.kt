package neiro.look

import androidx.compose.animation.core.CubicBezierEasing
import eu.kanade.tachiyomi.R
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** Android moves the windows by files, which say what [PageMove] does. */
class WindowMotionTest {

    @Test
    fun `the windows take as long as pages and stay side by side`() {
        for ((end, isRtl) in listOf("" to false, "_rtl" to true)) {
            val side = if (isRtl) "-100%p" else "100%p"
            val other = if (isRtl) "100%p" else "-100%p"
            file("beside_open_in$end").translate shouldBe Move(PageMove.OPEN_MS, side, "0")
            file("beside_open_out$end").translate shouldBe Move(PageMove.OPEN_MS, "0", other)
            file("beside_close_in$end").translate shouldBe Move(PageMove.CLOSE_MS, other, "0")
            file("beside_close_out$end").translate shouldBe Move(PageMove.CLOSE_MS, "0", side)
        }
    }

    @Test
    fun `over the last page a window is clear at its side only`() {
        for ((end, sign) in listOf("" to "", "_rtl" to "-")) {
            // PageMove.NEAR on a phone: dp would need Android 13
            val near = "${sign}12%p"
            file("over_open_in$end").apply {
                translate shouldBe Move(PageMove.OPEN_MS, near, "0")
                alpha shouldBe Fade(0, PageMove.CLEAR_MS, "0", "1")
            }
            file("over_close_out$end").apply {
                translate shouldBe Move(PageMove.CLOSE_MS, "0", near)
                alpha shouldBe Fade(PageMove.CLOSE_MS - PageMove.CLEAR_MS, PageMove.CLEAR_MS, "1", "0")
            }
        }
        file("over_open_out").alpha shouldBe Fade(0, PageMove.OPEN_MS, "1", "1")
        file("over_close_in").alpha shouldBe Fade(0, PageMove.CLOSE_MS, "1", "1")
    }

    @Test
    fun `a dialog's window fades`() {
        val dir = "../../../../presentation-core/src/main/res/anim"
        file("window_in", dir).alpha shouldBe Fade(0, 90, "0", "1")
        file("window_out", dir).alpha shouldBe Fade(0, LookMotion.AWAY_MS, "1", "0")
    }

    @Test
    fun `their curves are the pages'`() {
        fun curve(name: String): CubicBezierEasing {
            val path = parse("interpolator/neiro_$name.xml")
            fun at(name: String) = path.getAttribute("android:control$name").toFloat()
            return CubicBezierEasing(at("X1"), at("Y1"), at("X2"), at("Y2"))
        }
        curve("beside") shouldBe PageMove.BESIDE.easing
        curve("beside") shouldBe PageMove.BESIDE.closing
        curve("over") shouldBe PageMove.OVER.easing
        curve("over_close") shouldBe PageMove.OVER.closing
        for (side in listOf("", "_rtl")) {
            file("over_open_in$side").curve shouldBe "@interpolator/neiro_over"
            file("over_close_out$side").curve shouldBe "@interpolator/neiro_over_close"
        }
    }

    @Test
    fun `each way has its own files, mirrored from right to left`() {
        for (move in PageMove.entries) {
            for (opens in listOf(true, false)) {
                val files = listOf(false, true).map { WindowFiles.of(move, opens, it).names() }
                val name = "neiro_${move.name.lowercase()}_${if (opens) "open" else "close"}"
                files.first() shouldBe listOf("${name}_in", "${name}_out")
                // What only stays has no side
                files.last() shouldBe
                    files.first().map { if (File("$ANIM/${it}_rtl.xml").exists()) "${it}_rtl" else it }
            }
        }
    }

    private fun WindowFiles.names() = listOf(comes, goes).map { id ->
        R.anim::class.java.fields.single { it.getInt(null) == id }.name
    }

    private data class Move(val millis: Int, val from: String, val to: String)
    private data class Fade(val after: Int, val millis: Int, val from: String, val to: String)

    private class Anim(root: Element) {
        val curve = root.part("translate")?.getAttribute("android:interpolator")
        val translate = root.part("translate")?.run {
            Move(at("duration").toInt(), at("fromXDelta"), at("toXDelta"))
        }
        val alpha = root.part("alpha")?.run {
            Fade(at("startOffset").ifEmpty { "0" }.toInt(), at("duration").toInt(), at("fromAlpha"), at("toAlpha"))
        }

        private fun Element.part(name: String) =
            if (tagName == name) this else getElementsByTagName(name).item(0) as Element?

        private fun Element.at(name: String) = getAttribute("android:$name")
    }

    private fun file(name: String, dir: String = "anim") = Anim(parse("$dir/neiro_$name.xml"))

    private fun parse(path: String): Element = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        .parse(File("src/main/res/$path")).documentElement

    private companion object {
        const val ANIM = "src/main/res/anim"
    }
}
