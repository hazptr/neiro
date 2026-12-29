package neiro.downloads

import android.net.Uri
import android.provider.DocumentsContract
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.data.download.DownloadManager
import io.kotest.matchers.shouldBe
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import neiro.series.FakeSharedPreferences
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.domain.storage.service.StorageManager
import tachiyomi.domain.storage.service.StoragePreferences
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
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
    fun `the app's own storage isn't picked as a folder`() {
        val store = AndroidPreferenceStore(FakeSharedPreferences())
        val own = "file:///storage/emulated/0/Android/data/app.neiro/files"
        val preferences = StoragePreferences(mockk { every { path() } returns own }, store)
        val graph = DownloadLocation.graph
        val ownDownloads = mockk<OwnDownloads>(relaxed = true)
        val refused = ArrayList<String>()
        val refuse = DownloadLocation.refuse
        DownloadLocation.refuse = { refused += it }
        DownloadLocation.graph = {
            mockk {
                every { this@mockk.ownDownloads } returns ownDownloads
                every { storagePreferences } returns preferences
                every { storageManager } returns mockk { every { changes } returns MutableSharedFlow() }
            }
        }
        mockkStatic(Uri::class, DocumentsContract::class)
        every { Uri.parse(any()) } answers {
            val uri = firstArg<String>()
            mockk {
                every { authority } returns "com.android.externalstorage.documents"
                every { DocumentsContract.isTreeUri(this@mockk) } returns true
                every { DocumentsContract.getTreeDocumentId(this@mockk) } returns uri
            }
        }
        try {
            val theirs =
                listOf("primary:Android/data/app.neiro/files", "primary:android/data/app.neiro/files/downloads")
            theirs.forEach { DownloadLocation.picking().set(it) }
            refused shouldBe theirs
            verify(exactly = 0) { ownDownloads.pick(any()) }
            listOf("primary:Neiro", "primary:Android/data/app.neiro/files2", "1A2B-3C4D:Neiro", "primary:").forEach {
                // There is no notification to take away
                val _ = runCatching { DownloadLocation.picking().set(it) }
                verify(exactly = 1) { ownDownloads.pick(it) }
            }
            refused shouldBe theirs
        } finally {
            DownloadLocation.graph = graph
            DownloadLocation.refuse = refuse
            unmockkStatic(Uri::class, DocumentsContract::class)
        }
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
    fun `the request ends once the folder is back, and the queue goes on`() = runTest {
        val graph = DownloadLocation.graph
        val manager = mockk<DownloadManager>(relaxed = true)
        DownloadLocation.graph = { mockk { every { downloadManager } returns manager } }
        try {
            DownloadLocation.isGone = { true }
            DownloadLocation.ask()
            val waiting = launch { DownloadLocation.awaitBack() }
            advanceTimeBy(30.seconds)
            DownloadLocation.asking.value shouldBe true
            coVerify(exactly = 0) { manager.goOn() }
            DownloadLocation.isGone = { false }
            advanceTimeBy(3.seconds)
            waiting.isActive shouldBe false
            DownloadLocation.asking.value shouldBe false
            coVerify(exactly = 1) { manager.goOn() }
        } finally {
            DownloadLocation.graph = graph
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
