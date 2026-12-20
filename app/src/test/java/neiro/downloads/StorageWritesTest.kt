package neiro.downloads

import com.hippo.unifile.UniFile
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import tachiyomi.i18n.MR
import java.io.IOException

class StorageWritesTest {

    private val text = { res: dev.icerock.moko.resources.StringResource, path: String ->
        when (res) {
            MR.strings.storage_failed_to_create_directory -> "folder $path"
            else -> "file $path"
        }
    }

    // A folder the app may see but not write to: the storage hands back null
    private val dir = mockk<UniFile> {
        every { filePath } returns "/storage/emulated/0/Neiro/downloads/Src/Title"
        every { createDirectory(any()) } returns null
        every { createFile(any()) } returns null
    }

    @Test
    fun `a folder the storage refuses is an error naming it`() {
        val e = assertThrows<IOException> { StorageWrites.directory(dir, "Ch 1_tmp", text) }
        e.message shouldBe "folder /storage/emulated/0/Neiro/downloads/Src/Title/Ch 1_tmp"
    }

    @Test
    fun `a file the storage refuses is an error naming it`() {
        val e = assertThrows<IOException> { StorageWrites.file(dir, "001.tmp", text) }
        e.message shouldBe "file /storage/emulated/0/Neiro/downloads/Src/Title/001.tmp"
    }

    @Test
    fun `what the storage makes is returned`() {
        val made = mockk<UniFile>()
        val ok = mockk<UniFile> {
            every { createDirectory(any()) } returns made
            every { createFile(any()) } returns made
        }
        StorageWrites.directory(ok, "Ch 1_tmp", text) shouldBe made
        StorageWrites.file(ok, "001.tmp", text) shouldBe made
    }
}
