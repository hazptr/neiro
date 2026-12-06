package neiro.bgm

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlin.random.Random

class BgmStreamsTest {

    private val data = Random(7).nextBytes(300_000)

    /** Behaves like an archive entry stream: fills the given array from 0, ignoring offset and length. */
    private class ArrayStartStream(private val data: ByteArray) : InputStream() {
        private var position = 0
        override fun read(): Int = if (position < data.size) data[position++].toInt() and 0xFF else -1
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (position >= data.size) return -1
            val count = minOf(b.size, data.size - position, 10_000)
            System.arraycopy(data, position, b, 0, count)
            position += count
            return count
        }
    }

    @Test
    fun `reads land at the caller's offset`() {
        val reader = WholeBufferReader(ArrayStartStream(data))
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (true) {
            val count = reader.read(buffer, 100, 1000)
            if (count == -1) break
            out.write(buffer, 100, count)
        }
        out.toByteArray().contentEquals(data) shouldBe true
    }

    @Test
    fun `skip lands exactly on the position and stops at the end`() {
        val reader = WholeBufferReader(ArrayStartStream(data))
        reader.skip(123_457) shouldBe 123_457
        val buffer = ByteArray(3)
        reader.read(buffer, 0, 3) shouldBe 3
        buffer.contentEquals(data.copyOfRange(123_457, 123_460)) shouldBe true
        reader.skip(1_000_000) shouldBe data.size - 123_460L
        reader.read(buffer, 0, 3) shouldBe -1
    }

    @Test
    fun `copy stops past the cap`() {
        val input = data.inputStream()
        copyCapped(input::read, ByteArrayOutputStream(), cap = 100_000) shouldBe false
        val out = ByteArrayOutputStream()
        copyCapped(data.inputStream()::read, out, cap = data.size.toLong()) shouldBe true
        out.toByteArray().contentEquals(data) shouldBe true
    }
}
