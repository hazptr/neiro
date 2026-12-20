package neiro.downloads

import com.hippo.unifile.UniFile
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.domain.storage.service.StorageManager

class DownloadLocationTest {

    @AfterEach
    fun tearDown() {
        DownloadLocation.granted = { true }
    }

    @Test
    fun `an unset location, a file path, is a location only with all-files access`() {
        val default = "file:///storage/emulated/0/Neiro"
        DownloadLocation.granted(default) { false } shouldBe false
        DownloadLocation.granted(default) { true } shouldBe true
        DownloadLocation.granted("content://com.android.externalstorage.documents/tree/primary%3ANeiro") {
            false
        } shouldBe
            true
    }

    @Test
    fun `without a granted location there is no downloads folder, even one the storage hands out`() {
        val storage = mockk<StorageManager> { every { getDownloadsDirectory() } returns mockk<UniFile>() }
        DownloadLocation.granted = { false }
        DownloadLocation.root(storage) shouldBe null
        DownloadLocation.granted = { true }
        (DownloadLocation.root(storage) != null) shouldBe true
    }

    @Test
    fun `the kept rows' storage check reads no folder without a granted location`() {
        val fake = FakeDownloads()
        NotOnSource.graph = { fake.graph(mockk()) }
        try {
            DownloadLocation.granted = { false }
            NotOnSource.downloadsRootReadable() shouldBe false
            DownloadLocation.granted = { true }
            NotOnSource.downloadsRootReadable() shouldBe true
        } finally {
            NotOnSource.graph = { error("no app in tests") }
        }
    }
}
