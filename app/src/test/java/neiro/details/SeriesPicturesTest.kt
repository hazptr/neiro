package neiro.details

import android.content.Context
import android.net.Uri
import io.kotest.assertions.throwables.shouldThrow
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException
import java.io.InputStream

class SeriesPicturesTest {

    /** Never ends; more of it than the app has room for is a failure of its own. */
    private class Huge : InputStream() {
        private var given = 0L
        override fun read(): Int = 0
        override fun read(into: ByteArray, at: Int, most: Int): Int = most.also {
            given += it
            check(given < 100_000_000) { "All of it is read" }
        }
    }

    @Test
    fun `a file too large for a picture is refused before it is read whole`(@TempDir folder: File) {
        val file = mockk<Uri>()
        val context = mockk<Context> {
            every { cacheDir } returns folder
            every { contentResolver.openInputStream(file) } returns Huge()
        }
        val pictures =
            SeriesPictures(context, mockk(), mockk(), mockk(), mockk(), mockk(), mockk(), TestScope())
        val _ = shouldThrow<IOException> { runBlocking { pictures.cover(PictureFrom.Phone(file)) } }
    }
}
