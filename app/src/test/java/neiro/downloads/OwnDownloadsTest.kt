package neiro.downloads

import android.content.Context
import android.net.Uri
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.data.download.DownloadCache
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.util.system.workManager
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import neiro.migration.DownloadFiles
import neiro.series.FakeSharedPreferences
import neiro.storage.DownloadsMove
import neiro.storage.hasFolder
import neiro.storage.isMoving
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.domain.storage.service.StoragePreferences
import java.io.File

/** The move from the app's own storage as the app runs it, with the folder picked, gone, changed or given up. */
class OwnDownloadsTest {

    @TempDir
    lateinit var dir: File

    private val store = AndroidPreferenceStore(FakeSharedPreferences())
    private val preferences = StoragePreferences(mockk { every { path() } returns "/app" }, store)
    private val storage = FakeStorage()
    private val context = mockk<Context> { every { noBackupFilesDir } answers { dir } }
    private val cache = mockk<DownloadCache>(relaxed = true)
    private val queue = MutableStateFlow(listOf(mockk<eu.kanade.tachiyomi.data.download.model.Download>()))
    private var isRunning = false
    private val manager = mockk<DownloadManager>(relaxed = true) {
        every { isDownloaderRunning } answers { flowOf(isRunning) }
        every { queueState } returns queue
    }
    private val files = mockk<DownloadFiles>(relaxed = true) {
        every { locks } returns FolderLocks()
        every { place(any()) } returns null
        coEvery { withFolders<Unit>(any(), any()) } coAnswers { secondArg<suspend () -> Unit>()() }
    }
    private val changes = MutableSharedFlow<Unit>(replay = 1)
    private lateinit var ownDownloads: OwnDownloads
    private val graphBefore = DownloadLocation.graph

    /** The folders there are. */
    private val reachable = hashSetOf("/app", "/card")

    /** The app started again. */
    private fun restart() {
        ownDownloads = OwnDownloads(context, preferences, files, manager, cache, store)
        ownDownloads.storage = storage
    }

    @BeforeEach
    fun setUp() {
        mockkStatic(Uri::class)
        every { Uri.parse(any()) } answers {
            mockk {
                every { path } returns firstArg<String>()
            }
        }
        mockkStatic(UniFile::class)
        every { UniFile.fromUri(any(), any()) } answers { folder(secondArg<Uri>().path!!) }
        mockkStatic("eu.kanade.tachiyomi.util.system.WorkManagerExtensionsKt")
        every { context.workManager } returns mockk()
        mockkObject(OwnDownloadsWorker.Companion)
        every { OwnDownloadsWorker.start(any()) } returns Unit
        DownloadLocation.graph = {
            mockk {
                every { storagePreferences } returns preferences
                every { downloadManager } returns manager
                every { storageManager } returns mockk { every { changes } returns this@OwnDownloadsTest.changes }
            }
        }
        DownloadLocation.isGone = { preferences.hasFolder && preferences.baseStorageDirectory.get() !in reachable }
        storage.putFolder("/app/downloads/Src/One", "Ch 1", mapOf("001.jpg" to "one".toByteArray()))
        val _ = storage.mkdirs("/card/downloads")
        val _ = storage.mkdirs("/usb/downloads")
        restart()
    }

    private fun folder(path: String): UniFile = mockk {
        every { exists() } returns (path in reachable)
        every { createDirectory("downloads") } returns mockk {
            every { uri } returns mockk { every { this@mockk.toString() } returns "$path/downloads" }
        }
    }

    @AfterEach
    fun tearDown() {
        DownloadLocation.graph = graphBefore
        DownloadLocation.isGone = { false }
        unmockkObject(OwnDownloadsWorker.Companion)
        unmockkStatic("eu.kanade.tachiyomi.util.system.WorkManagerExtensionsKt")
        unmockkStatic(UniFile::class)
        unmockkStatic(Uri::class)
    }

    /** As the picker does ([DownloadLocation.picking]). */
    private fun pick(folder: String) {
        if (!preferences.hasFolder) preferences.downloadsMove.set(DownloadsMove.COPYING)
        preferences.baseStorageDirectory.set(folder)
    }

    private fun run() = runBlocking { ownDownloads.run() }

    private val move get() = preferences.downloadsMove.get()

    private fun at(root: String) = storage.snapshot("$root/downloads").values.filter { it.isNotEmpty() }

    @Test
    fun `a folder picked later gets the downloads, then the queue starts`() {
        isRunning = true
        pick("/card")
        preferences.isMoving shouldBe true
        run()
        move shouldBe DownloadsMove.NONE
        ownDownloads.state.value shouldBe null
        at("/card") shouldBe listOf("one")
        at("/app") shouldBe emptyList()
        coVerify { manager.pauseDownloads() }
        verify { cache.invalidateCache() }
        verify(exactly = 1) { manager.startDownloads() }
    }

    @Test
    fun `gone meanwhile, the downloads stay in the app until the folder is back`() {
        pick("/card")
        reachable -= "/card"
        run()
        move shouldBe DownloadsMove.COPYING
        // Said as a folder that is gone
        ownDownloads.state.value shouldBe null
        at("/app") shouldBe listOf("one")
        verify(exactly = 0) { manager.startDownloads() }
        restart()
        reachable += "/card"
        run()
        at("/card") shouldBe listOf("one")
    }

    @Test
    fun `one that can't be written to is said, and another can be picked`() {
        storage.syncFails = { true }
        pick("/card")
        run()
        ownDownloads.state.value shouldBe MoveState.Stuck(null)
        storage.syncFails = { false }
        reachable += "/usb"
        pick("/usb")
        run()
        move shouldBe DownloadsMove.NONE
        at("/usb") shouldBe listOf("one")
        at("/card") shouldBe emptyList()
    }

    @Test
    fun `called off, the app has no folder again and its downloads are where they were`() {
        storage.syncFails = { true }
        pick("/card")
        run()
        ownDownloads.cancel()
        move shouldBe DownloadsMove.BACK
        runBlocking { changes.emit(Unit) }
        // Stopped before it was done
        restart()
        storage.syncFails = { false }
        run()
        preferences.hasFolder shouldBe false
        move shouldBe DownloadsMove.NONE
        at("/app") shouldBe listOf("one")
        at("/card") shouldBe emptyList()
        verify { manager.startDownloads() }
    }

    @Test
    fun `once all is in the folder it can't be called off`() {
        pick("/card")
        preferences.downloadsMove.set(DownloadsMove.CLEARING)
        ownDownloads.cancel()
        move shouldBe DownloadsMove.CLEARING
    }

    @Test
    fun `stopped while a folder was being picked, nothing was picked`() {
        preferences.downloadsMove.set(DownloadsMove.COPYING)
        run()
        move shouldBe DownloadsMove.NONE
        preferences.hasFolder shouldBe false
        at("/app") shouldBe listOf("one")
    }

    @Test
    fun `an update starts a queue that waited for a folder, once`() {
        runBlocking { ownDownloads.freeQueue() }
        verify(exactly = 1) { manager.startDownloads() }
        restart()
        runBlocking { ownDownloads.freeQueue() }
        verify(exactly = 1) { manager.startDownloads() }
    }

    @Test
    fun `an update leaves a queue alone with a folder`() {
        preferences.baseStorageDirectory.set("/card")
        runBlocking { ownDownloads.freeQueue() }
        verify(exactly = 0) { manager.startDownloads() }
    }
}
