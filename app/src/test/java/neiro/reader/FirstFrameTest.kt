package neiro.reader

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.nio.ByteBuffer

class FirstFrameTest {

    private fun bytes(vararg parts: Any): ByteArray = parts.fold(ByteArray(0)) { all, part ->
        all + when (part) {
            is String -> part.toByteArray(Charsets.ISO_8859_1)
            is Int -> byteArrayOf(part.toByte())
            is ByteArray -> part
            else -> error("$part")
        }
    }

    // A GIF with a palette of four colours; its frames hold two blocks, the first with bytes that look like an end.
    private val gifHeader = bytes("GIF89a", 4, 0, 4, 0, 0x81, 0, 0, ByteArray(12) { 7 })
    private val gifLoop = bytes(0x21, 0xFF, 11, "NETSCAPE2.0", 3, 1, 0, 0, 0)
    private val gifControl = bytes(0x21, 0xF9, 4, 0, 10, 0, 0, 0)
    private fun gifImage(palette: Boolean) = bytes(
        0x2C, 0, 0, 0, 0, 4, 0, 4, 0, if (palette) 0x80 else 0, if (palette) ByteArray(6) { 9 } else "",
        2, 3, 0, 0x3B, 0x2C, 2, 5, 5, 0,
    )
    private val gifStart = gifHeader + gifLoop + gifControl + gifImage(palette = true)
    private val gif = gifStart + gifControl + gifImage(palette = false) + bytes(0x3B)

    private fun png(name: String, data: ByteArray) =
        bytes(0, 0, 0, data.size, name, data, "crc.")
    private val pngHeader = bytes("\u0089PNG\r\n\u001a\n", png("IHDR", ByteArray(13)))
    private val pngImage = png("IDAT", bytes(1, 2, 3)) + png("IDAT", bytes(4))
    private val pngEnd = bytes(0, 0, 0, 0, "IEND", 0xAE, 0x42, 0x60, 0x82)
    private val apngStart = pngHeader + png("acTL", ByteArray(8)) + png("PLTE", bytes(5, 5, 5)) +
        png("fcTL", ByteArray(26)) + pngImage
    private val apng = apngStart + png("fcTL", ByteArray(26)) + png("fdAT", bytes(0, 0, 0, 2, 9)) + pngEnd

    private fun webp(flags: Int, vararg chunks: ByteArray): ByteArray {
        val body = bytes("WEBP", "VP8X", 10, 0, 0, 0, flags, ByteArray(9), *chunks)
        return bytes("RIFF", body.size, 0, 0, 0, body)
    }
    private val webpLoop = bytes("ANIM", 6, 0, 0, 0, ByteArray(6))
    private val webpFrame = bytes("ANMF", 5, 0, 0, 0, ByteArray(5) { 3 }, 0)
    private val webp = webp(0x1E, webpLoop, webpFrame, webpFrame, bytes("EXIF", 2, 0, 0, 0, 1, 1))

    /** The first frame, and how much of the file it took. */
    private fun firstCut(file: ByteArray): Pair<Int, ByteArray>? =
        (0..file.size).firstNotNullOfOrNull { size ->
            // What isn't in yet is junk, which mustn't count
            FirstFrame.cut(file.copyOf(size) + ByteArray(50) { 0x2C }, size)?.let { size to it }
        }

    @Test
    fun `the first frame of a GIF is a file of its own as soon as it is in`() {
        val (size, cut) = firstCut(gif)!!
        size shouldBe gifStart.size
        cut shouldBe gifStart + bytes(0x3B)
    }

    @Test
    fun `the first frame of an animated WebP is a file of its own as soon as it is in`() {
        val (size, cut) = firstCut(webp)!!
        size shouldBe 12 + 18 + webpLoop.size + webpFrame.size
        // Without the Exif and XMP that come after the frames
        cut shouldBe webp(0x12, webpLoop, webpFrame)
    }

    @Test
    fun `the first frame of an animated PNG is a still image once the next chunk starts`() {
        val (size, cut) = firstCut(apng)!!
        size shouldBe apngStart.size + 8
        cut shouldBe pngHeader + png("PLTE", bytes(5, 5, 5)) + pngImage + pngEnd
    }

    @Test
    fun `tells animations from still images by their start`() {
        fun decided(file: ByteArray) = (0..file.size).firstNotNullOfOrNull { size ->
            FirstFrame.isAnimation(file.copyOf(size) + ByteArray(50) { 0xFF.toByte() }, size)?.let { size to it }
        }
        decided(gif) shouldBe (4 to true)
        decided(webp) shouldBe (21 to true)
        decided(apng) shouldBe (apngStart.size - pngImage.size + 8 to true)

        decided(bytes(0xFF, 0xD8, 0xFF, 0xE0, 0, 16, "JFIF")) shouldBe (4 to false)
        decided(webp(0x10, bytes("VP8 ", 2, 0, 0, 0, 1, 1))) shouldBe (21 to false)
        decided(pngHeader + pngImage + pngEnd) shouldBe (pngHeader.size + 8 to false)
        // The still image isn't part of the animation
        decided(pngHeader + png("acTL", ByteArray(8)) + pngImage + apng)!!.second shouldBe false
    }

    @Test
    fun `reads a download no further than the first frame`() {
        var read = 0
        val slow = object : InputStream() {
            override fun read() = error("one at a time")
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (read == gif.size) return -1
                val n = minOf(5, len, gif.size - read)
                gif.copyInto(b, off, read, read + n)
                read += n
                return n
            }
        }
        val reader = FirstFrameReader(slow)
        reader.isAnimation() shouldBe true
        read shouldBe 5
        reader.cut() shouldBe gifStart + bytes(0x3B)
        (read in gifStart.size..gifStart.size + 4) shouldBe true
        reader.whole().readBytes() shouldBe gif
    }

    @Test
    fun `gives up on a broken file and on a page no longer wanted`() {
        FirstFrameReader(ByteArrayInputStream(gifStart.copyOf(gifStart.size - 1))).cut() shouldBe null
        FirstFrameReader(ByteArrayInputStream(ByteArray(0))).isAnimation() shouldBe false
        var asked = 0
        FirstFrameReader(ByteArrayInputStream(gif)) { asked++ < 0 }.cut() shouldBe null
    }

    @Test
    fun `an empty first frame is not worth showing`() {
        fun image(vararg pixels: Long) = ByteBuffer.allocateDirect(pixels.size * 4).also { buffer ->
            pixels.forEach { buffer.putInt(it.toInt()) }
            buffer.flip()
        }
        FirstFrame.isBlank(image(0xFF000000, 0x00FF0000, 0)) shouldBe true
        FirstFrame.isBlank(image(0x000000FF, 0x000000FF, 0x000000FF)) shouldBe true
        FirstFrame.isBlank(image(0x000000FF, 0x000000FF, 0x0A0000FF)) shouldBe false
        FirstFrame.isBlank(image(0, 0, 0x000000FF)) shouldBe false
    }
}
