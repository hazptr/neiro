package neiro.downloads

import com.hippo.unifile.UniFile
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.domain.storage.service.StorageManager

class DownloadLocationTest {

    private var notified = 0

    init {
        DownloadLocation.notify = { notified++ }
    }

    @AfterEach
    fun tearDown() {
        DownloadLocation.granted = { true }
        DownloadLocation.cancelled()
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

    @Test
    fun `downloads start only with a location, else the prompt is asked for, by notification with no screen`() {
        DownloadLocation.granted = { true }
        DownloadLocation.holdsBack() shouldBe false
        DownloadLocation.asking.value shouldBe false

        DownloadLocation.granted = { false }
        DownloadLocation.holdsBack() shouldBe true
        DownloadLocation.asking.value shouldBe true
        notified shouldBe 1

        DownloadLocation.cancelled()
        DownloadLocation.shown(true)
        try {
            DownloadLocation.holdsBack() shouldBe true
            DownloadLocation.asking.value shouldBe true
            notified shouldBe 1
        } finally {
            DownloadLocation.shown(false)
        }
    }
}
