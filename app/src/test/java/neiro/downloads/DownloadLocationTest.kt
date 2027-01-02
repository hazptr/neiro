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
import io.mockk.spyk
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import neiro.series.FakeSharedPreferences
import neiro.storage.DownloadsMove
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.domain.storage.service.StorageManager
import tachiyomi.domain.storage.service.StoragePreferences
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class DownloadLocationTest {

    private var notified = 0
    private var isGone = false
    private var isMoving = false
    private val manager = mockk<DownloadManager>(relaxed = true)
    private val ownDownloads = mockk<OwnDownloads>(relaxed = true)

    private fun request(
        location: DownloadLocation = mockk {
            every { isGone() } answers { isGone }
            every { isMoving() } answers { isMoving }
        },
        preferences: StoragePreferences = mockk(),
    ) = FolderRequest(
        context = mockk(),
        location = location,
        preferences = preferences,
        downloadCache = mockk(),
        startFolder = { null },
        downloadManager = lazyOf(manager),
        downloadQueue = lazyOf(
            mockk {
                every { say } returns { if (it == QueueWait.FOLDER) notified++ }
            },
        ),
        ownDownloads = lazyOf(ownDownloads),
    )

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
        val refused = ArrayList<String>()
        val storage = mockk<StorageManager> { every { changes } returns MutableSharedFlow() }
        val request = request(DownloadLocation(mockk(), preferences, storage), preferences)
        request.refuse = { refused += it }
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
            theirs.forEach { request.picking().set(it) }
            refused shouldBe theirs
            verify(exactly = 0) { ownDownloads.pick(any()) }
            listOf("primary:Neiro", "primary:Android/data/app.neiro/files2", "1A2B-3C4D:Neiro", "primary:").forEach {
                request.picking().set(it)
                verify(exactly = 1) { ownDownloads.pick(it) }
            }
            refused shouldBe theirs
        } finally {
            unmockkStatic(Uri::class, DocumentsContract::class)
        }
    }

    /** What [FolderRequest.picking] has done, in order, a folder having been picked and the storage having followed. */
    private fun picked(move: DownloadsMove): List<String> {
        val done = Collections.synchronizedList(ArrayList<String>())
        val changes = MutableSharedFlow<Unit>()
        val preferences = StoragePreferences(
            mockk { every { path() } returns "file:///own" },
            AndroidPreferenceStore(FakeSharedPreferences()),
        )
        val location = DownloadLocation(mockk(), preferences, mockk { every { this@mockk.changes } returns changes })
        val isOn = CountDownLatch(1)
        fun goesOn(what: String) {
            done += "$what, ${location.picks.value} picked"
            isOn.countDown()
        }
        every { ownDownloads.pick(any()) } answers {
            done += "pick, ${changes.subscriptionCount.value} listening"
            preferences.downloadsMove.set(move)
        }
        every { ownDownloads.start() } answers { goesOn("move") }
        every { manager.startDownloads() } answers { goesOn("queue") }
        mockkStatic(Uri::class, DocumentsContract::class)
        every { Uri.parse(any()) } returns mockk { every { authority } returns "another" }
        try {
            val request = request(location, preferences)
            request.ask()
            request.picking().set("content://another/tree/1")
            done += "asking ${request.asking.value}"
            runBlocking { changes.emit(Unit) }
            isOn.await(10, TimeUnit.SECONDS) shouldBe true
        } finally {
            unmockkStatic(Uri::class, DocumentsContract::class)
        }
        return done.toList()
    }

    @Test
    fun `a pick listens for the storage before it changes anything, then moves or starts the queue, not both`() {
        picked(DownloadsMove.COPYING) shouldBe listOf("pick, 1 listening", "asking false", "move, 1 picked")
        picked(DownloadsMove.NONE) shouldBe listOf("pick, 1 listening", "asking false", "queue, 1 picked")
    }

    @Test
    fun `without a granted location there is no downloads folder, even one the storage hands out`() {
        val storage = mockk<StorageManager> { every { getDownloadsDirectory() } returns mockk<UniFile>() }
        val location = spyk(DownloadLocation(mockk(), mockk(), storage))
        every { location.granted() } returns false
        location.root() shouldBe null
        every { location.granted() } returns true
        (location.root() != null) shouldBe true
    }

    @Test
    fun `the kept rows' storage check reads no folder without a granted location`() {
        val fake = FakeDownloads()
        NotOnSource.graph = { fake.graph(mockk()) }
        try {
            fake.isGranted = false
            NotOnSource.downloadsRootReadable() shouldBe false
            fake.isGranted = true
            NotOnSource.downloadsRootReadable() shouldBe true
        } finally {
            NotOnSource.graph = { error("no app in tests") }
        }
    }

    @Test
    fun `downloads wait for a folder that is gone and ask for one, by notification with no screen`() {
        val request = request()
        request.holdsBack() shouldBe false
        request.asking.value shouldBe false

        isGone = true
        request.holdsBack() shouldBe true
        request.asking.value shouldBe true
        notified shouldBe 1

        request.cancelled()
        request.shown(true)
        request.holdsBack() shouldBe true
        request.asking.value shouldBe true
        notified shouldBe 1
    }

    @Test
    fun `the request ends once the folder is back, and the queue goes on`() = runTest {
        val request = request()
        isGone = true
        request.ask()
        val waiting = launch { request.awaitBack() }
        advanceTimeBy(30.seconds)
        request.asking.value shouldBe true
        coVerify(exactly = 0) { manager.goOn() }
        isGone = false
        advanceTimeBy(3.seconds)
        waiting.isActive shouldBe false
        request.asking.value shouldBe false
        coVerify(exactly = 1) { manager.goOn() }
    }

    @Test
    fun `downloads wait without a word for those made before a folder was picked to get there`() {
        isMoving = true
        val request = request()
        request.holdsBack() shouldBe true
        request.asking.value shouldBe false
        notified shouldBe 0
    }
}
