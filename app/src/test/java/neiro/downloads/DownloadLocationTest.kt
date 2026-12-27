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
        DownloadLocation.isGone = { false }
        DownloadLocation.isMoving = { false }
        DownloadLocation.cancelled()
    }

    @Test
    fun `a file path is a folder while it can be written to, a picked one until its grant is taken away`() {
        val path = "file:///storage/emulated/0/Neiro"
        DownloadLocation.granted(path, canWrite = { false }, isHeld = { true }) shouldBe false
        DownloadLocation.granted(path, canWrite = { true }, isHeld = { false }) shouldBe true
        val picked = "content://com.android.externalstorage.documents/tree/primary%3ANeiro"
        DownloadLocation.granted(picked, canWrite = { false }, isHeld = { true }) shouldBe true
        DownloadLocation.granted(picked, canWrite = { true }, isHeld = { false }) shouldBe false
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
    fun `downloads wait for a folder that is gone and ask for one, by notification with no screen`() {
        DownloadLocation.isGone = { false }
        DownloadLocation.holdsBack() shouldBe false
        DownloadLocation.asking.value shouldBe false

        DownloadLocation.isGone = { true }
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

    @Test
    fun `downloads wait without a word for those made before a folder was picked to get there`() {
        DownloadLocation.isGone = { false }
        DownloadLocation.isMoving = { true }
        DownloadLocation.holdsBack() shouldBe true
        DownloadLocation.asking.value shouldBe false
        notified shouldBe 0
    }
}
