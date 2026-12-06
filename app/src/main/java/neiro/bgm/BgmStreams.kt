package neiro.bgm

import java.io.InputStream
import java.io.OutputStream

private const val CHUNK_BYTES = 64 * 1024

/**
 * Reads [stream] only into whole arrays of its own. Archive entry streams fill the array they are
 * given from its start, whatever offset and length are asked for, so neither a caller's offset nor
 * [InputStream.skip], which reads into a shared array with a shorter length near the end, is safe.
 */
class WholeBufferReader(private val stream: InputStream) {

    private val chunk = ByteArray(CHUNK_BYTES)
    private var start = 0
    private var end = 0

    /** Like [InputStream.read]: up to [length] bytes into [buffer] at [offset], or -1 at the end. */
    fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (!fill()) return -1
        val count = minOf(length, end - start)
        System.arraycopy(chunk, start, buffer, offset, count)
        start += count
        return count
    }

    /** Skips up to [count] bytes and returns how many were skipped, fewer only at the end. */
    fun skip(count: Long): Long {
        var skipped = 0L
        while (skipped < count && fill()) {
            val step = minOf(count - skipped, (end - start).toLong()).toInt()
            start += step
            skipped += step
        }
        return skipped
    }

    private fun fill(): Boolean {
        while (start == end) {
            val read = stream.read(chunk, 0, chunk.size)
            if (read == -1) return false
            start = 0
            end = read
        }
        return true
    }
}

/**
 * Copies from [read] (a [InputStream.read]-like function, -1 at the end) to [output] until the end,
 * and returns false as soon as more than [cap] bytes have come. [onChunk] runs before each read.
 */
fun copyCapped(read: (ByteArray, Int, Int) -> Int, output: OutputStream, cap: Long, onChunk: () -> Unit = {}): Boolean {
    val buffer = ByteArray(CHUNK_BYTES)
    var total = 0L
    while (true) {
        onChunk()
        val count = read(buffer, 0, buffer.size)
        if (count == -1) return true
        total += count
        if (total > cap) return false
        output.write(buffer, 0, count)
    }
}
