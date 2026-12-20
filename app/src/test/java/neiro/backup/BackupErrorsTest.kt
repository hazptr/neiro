package neiro.backup

import eu.kanade.tachiyomi.data.backup.BackupReader
import io.kotest.matchers.shouldBe
import kotlinx.serialization.SerializationException
import kotlinx.serialization.protobuf.ProtoBuf
import okio.Buffer
import org.junit.jupiter.api.Test
import java.io.EOFException
import java.io.IOException

class BackupErrorsTest {

    @Test
    fun `the reader's reason follows the outer message, without the wrappers that repeat it`() {
        // As the validator throws it: IllegalStateException(e) around the decoder's IOException(message, cause)
        val error =
            IllegalStateException(IOException("Backup file is corrupted", IOException("Invalid field number 0")))

        BackupErrors.describe(error) shouldBe "Backup file is corrupted: Invalid field number 0"
    }

    @Test
    fun `a cause without a message shows its class`() {
        val error = IllegalStateException(IOException("Backup file is corrupted", EOFException()))

        BackupErrors.describe(error) shouldBe "Backup file is corrupted: EOFException"
    }

    @Test
    fun `a decoding failure keeps its own message`() {
        val decoding = SerializationException("Unexpected EOF")
        val error = IOException("Backup file is corrupted", IOException(decoding))

        BackupErrors.describe(error) shouldBe "Backup file is corrupted: Unexpected EOF"
    }

    @Test
    fun `a file that isn't a backup names what the reader found`() {
        // A zip (an APK picked by mistake) is neither gzip nor a backup's protobuf
        val zip = Buffer().write(byteArrayOf(0x50, 0x4b, 0x03, 0x04, 0x14, 0x00, 0x08, 0x00))
        val read = runCatching { BackupReader(zip, ProtoBuf).nextEntry() }.exceptionOrNull()!!

        BackupErrors.describe(IllegalStateException(IOException("Backup file is corrupted", read))) shouldBe
            "Backup file is corrupted: ${read.message}"
    }

    @Test
    fun `a looping cause chain still ends`() {
        val outer = IOException("outer")
        val inner = IOException("inner", outer)
        outer.initCause(inner)

        BackupErrors.describe(outer).split(": ").size shouldBe 8
    }
}
