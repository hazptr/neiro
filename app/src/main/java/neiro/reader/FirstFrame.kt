package neiro.reader

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.SequenceInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The first frame of an animation as a file of its own. The image decoder opens a GIF or an animated WebP only with
 * all of it in, and unpacks every frame of a GIF before it gives the first.
 */
object FirstFrame {

    /** Whether a file that starts with the first [size] bytes of [data] is an animation; null if they don't tell. */
    fun isAnimation(data: ByteArray, size: Int): Boolean? {
        val file = Bytes(data, size)
        return when {
            size < GIF.length -> null

            // Only its end tells a GIF of one frame.
            file.has(GIF, 0) -> true

            file.has(PNG, 0) -> isAnimatedPng(file)

            file.has(RIFF, 0) -> when {
                size < WEBP_FLAGS + 1 -> null
                else -> file.has(WEBP, 8) && file.has(VP8X, RIFF_HEADER) && file.byte(WEBP_FLAGS) and WEBP_ANIMATED != 0
            }

            else -> false
        }
    }

    /** The first frame of an animation as a file; null while it isn't whole within [size] bytes. */
    fun cut(data: ByteArray, size: Int): ByteArray? {
        val file = Bytes(data, size)
        return when {
            file.has(GIF, 0) -> cutGif(file)
            file.has(PNG, 0) -> cutPng(file)
            file.has(RIFF, 0) -> cutWebp(file)
            else -> null
        }
    }

    /** Whether an RGBA image has nothing to see: all transparent, or all of one colour. */
    fun isBlank(pixels: ByteBuffer): Boolean {
        val rgba = pixels.duplicate().order(ByteOrder.BIG_ENDIAN).asIntBuffer()

        // The colour of a transparent pixel doesn't matter.
        fun next() = rgba.get().let { if (it and 0xFF == 0) 0 else it }
        if (!rgba.hasRemaining()) return true
        val first = next()
        while (rgba.hasRemaining()) if (next() != first) return false
        return true
    }

    private fun cutGif(file: Bytes): ByteArray? {
        fun colorTable(flags: Int) = if (flags and 0x80 != 0) 3 shl ((flags and 7) + 1) else 0

        if (file.size < GIF_HEADER) return null
        var at = GIF_HEADER + colorTable(file.byte(10))
        while (at < file.size) {
            val isImage = when (file.byte(at)) {
                0x2C -> true
                0x21 -> false
                else -> return null
            }
            at += if (isImage) {
                if (at + 10 > file.size) return null
                // And the code size.
                10 + colorTable(file.byte(at + 9)) + 1
            } else {
                2
            }
            while (true) {
                if (at >= file.size) return null
                val length = file.byte(at++)
                if (length == 0) break
                at += length
            }
            if (isImage) return file.data.copyOf(at + 1).also { it[at] = 0x3B }
        }
        return null
    }

    private fun cutWebp(file: Bytes): ByteArray? {
        var at = RIFF_HEADER
        while (at + 8 <= file.size) {
            val length = file.intLe(at + 4)
            // Padded to an even length.
            val end = at + 8L + length + (length and 1)
            if (length < 0 || end > file.size) return null
            if (file.has(ANMF, at)) {
                return file.data.copyOf(end.toInt()).also {
                    ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).putInt(4, it.size - 8)
                    // What the flags name and comes after the frames is gone.
                    it[WEBP_FLAGS] = (file.byte(WEBP_FLAGS) and WEBP_TRAILING.inv()).toByte()
                }
            }
            at = end.toInt()
        }
        return null
    }

    /** False too for one whose still image isn't its first frame. */
    private fun isAnimatedPng(file: Bytes): Boolean? {
        var animated = false
        var hasFrame = false
        file.pngChunks { at, _ ->
            when {
                file.has("acTL", at + 4) -> animated = true
                file.has("fcTL", at + 4) -> hasFrame = true
                file.has("IDAT", at + 4) -> return animated && hasFrame
            }
        }
        return null
    }

    private fun cutPng(file: Bytes): ByteArray? {
        // As a still image: without the chunks of the animation.
        val kept = mutableListOf(0 until PNG_HEADER)
        var hasImage = false
        file.pngChunks { at, end ->
            when {
                file.has("IDAT", at + 4) -> hasImage = true

                hasImage -> {
                    val cut = ByteArray(kept.sumOf { it.count() } + PNG_END.size)
                    var to = 0
                    kept.forEach {
                        file.data.copyInto(cut, to, it.first, it.last + 1)
                        to += it.count()
                    }
                    PNG_END.copyInto(cut, to)
                    return cut
                }
            }
            // Not in yet: a chunk is only asked about by its name above.
            if (end > file.size) return null
            if (!file.has("acTL", at + 4) && !file.has("fcTL", at + 4)) kept += at until end.toInt()
        }
        return null
    }

    /** Each chunk whose length and name are in, with its start and its end. */
    private inline fun Bytes.pngChunks(block: (Int, Long) -> Unit) {
        var at = PNG_HEADER.toLong()
        while (at + 8 <= size) {
            val length = intBe(at.toInt())
            if (length < 0) return
            val end = at + 12 + length
            block(at.toInt(), end)
            at = end
        }
    }

    private class Bytes(val data: ByteArray, val size: Int) {
        fun byte(at: Int) = data[at].toInt() and 0xFF
        fun intBe(at: Int) = (byte(at) shl 24) or (byte(at + 1) shl 16) or (byte(at + 2) shl 8) or byte(at + 3)
        fun intLe(at: Int) = Integer.reverseBytes(intBe(at))
        fun has(text: String, at: Int) = at + text.length <= size && text.indices.all { byte(at + it) == text[it].code }
    }

    private const val GIF = "GIF8"
    private const val GIF_HEADER = 13

    private const val PNG = "\u0089PNG"
    private const val PNG_HEADER = 8
    private val PNG_END = byteArrayOf(0, 0, 0, 0, 0x49, 0x45, 0x4E, 0x44, 0xAE.toByte(), 0x42, 0x60, 0x82.toByte())

    private const val RIFF = "RIFF"
    private const val RIFF_HEADER = 12
    private const val WEBP = "WEBP"
    private const val VP8X = "VP8X"
    private const val ANMF = "ANMF"
    private const val WEBP_FLAGS = 20
    private const val WEBP_ANIMATED = 0x02

    /** Exif and XMP. */
    private const val WEBP_TRAILING = 0x0C
}

/** Reads [input] as far as [FirstFrame] needs it. [ready] waits for more to read; false gives up. */
class FirstFrameReader(private val input: InputStream, private val ready: () -> Boolean = { true }) {
    private var data = ByteArray(1 shl 16)
    private var size = 0

    /** Whether it's an animation. */
    fun isAnimation(): Boolean = readUntil(FirstFrame::isAnimation) == true

    /** The first frame as a file; null if there is none. */
    fun cut(): ByteArray? = readUntil(FirstFrame::cut)

    /** The input from its start, what was read of it included. */
    fun whole(): InputStream = SequenceInputStream(ByteArrayInputStream(data, 0, size), input)

    private inline fun <T : Any> readUntil(find: (ByteArray, Int) -> T?): T? {
        while (true) {
            find(data, size)?.let { return it }
            if (!ready()) return null
            if (size == data.size) data = data.copyOf(size * 2)
            val read = input.read(data, size, data.size - size)
            if (read < 0) return null
            size += read
        }
    }
}
