package neiro.downloads

import androidx.work.ListenableWorker.Result
import com.hippo.unifile.UniFile
import dev.icerock.moko.resources.StringResource
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.data.download.DownloadNotifier
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.data.download.DownloadStore
import eu.kanade.tachiyomi.data.download.DownloadWorker
import eu.kanade.tachiyomi.data.download.Downloader
import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.util.storage.DiskUtil
import eu.kanade.tachiyomi.util.system.NetworkState
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.spyk
import io.mockk.unmockkObject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import neiro.library.LibraryUpdateProgress
import neiro.series.FakeSharedPreferences
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.download.service.DownloadPreferences
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.i18n.MR
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** Mihon's downloader and its worker with what stops them: failures, no connection, a pause, the system. */
@OptIn(ExperimentalCoroutinesApi::class)
class DownloadQueueTest {

    private val store = AndroidPreferenceStore(FakeSharedPreferences())
    private val manga = Manga.create().copy(id = 1, source = 5, title = "Series")
    private val scopes = ArrayList<CoroutineScope>()

    /** Chapters whose files are there: they are done as soon as it is their turn. */
    private val good = setOf(1L, 2L, 3L)

    /** What the source does for the others' pages. */
    private var pages: suspend () -> Nothing = { throw IOException("Sold here") }
    private val asked = CopyOnWriteArrayList<String>()
    private val source = mockk<HttpSource> {
        every { id } returns 5
        coEvery { getPageList(any()) } coAnswers {
            asked += firstArg<eu.kanade.tachiyomi.source.model.SChapter>().url
            pages()
        }
    }
    private val sources = mockk<SourceManager> { coEvery { get(5L) } returns source }
    private val folder = mockk<UniFile>(relaxed = true) {
        every { findFile(any()) } answers {
            val name = firstArg<String>()
            mockk<UniFile>(relaxed = true).takeIf { name.endsWith(".cbz") && good.any { name.startsWith("c$it") } }
        }
    }
    private val provider = spyk(DownloadProvider(mockk(), mockk(), LibraryPreferences(store))) {
        coEvery { getMangaDir(any(), any()) } returns kotlin.Result.success(folder)
        coEvery { findDownloadedChapterIds(any(), any(), any()) } returns emptySet()
    }

    /** On Wi-Fi, with downloads for Wi-Fi only, as is the default. */
    private var connection = WIFI
    private val connectionChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val said = CopyOnWriteArrayList<QueueWait?>()
    private val messages = CopyOnWriteArrayList<StringResource>()
    private var restarts = 0

    private var isMoveStuck = false

    private inner class App(left: List<Download> = emptyList(), restoring: suspend () -> Unit = {}) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default).also { scopes += it }
        val queue = DownloadQueue(mockk(relaxed = true), DownloadPreferences(store), store).also {
            it.connection = { connection }
            it.connectionChanges = { connectionChanges }
            it.isMoveStuck = { isMoveStuck }
            it.notes = mockk(relaxed = true)
            it.say = { wait -> said += wait }
            it.message = { text -> messages += text }
        }
        val downloader = Downloader(
            scope = scope,
            context = mockk(relaxed = true),
            provider = provider,
            cache = mockk(relaxed = true),
            sourceManager = sources,
            chapterCache = mockk(relaxed = true),
            downloadPreferences = DownloadPreferences(store),
            xml = mockk(relaxed = true),
            getCategories = mockk(relaxed = true),
            getTracks = mockk(relaxed = true),
            chapterAudio = mockk(relaxed = true),
            store = mockk<DownloadStore>(relaxed = true) {
                coEvery { restore() } coAnswers {
                    restoring()
                    left
                }
            },
            notifier = mockk<DownloadNotifier>(relaxed = true),
            neiroQueue = queue,
        )
        val manager = DownloadManager(
            context = mockk(relaxed = true),
            provider = provider,
            cache = mockk(relaxed = true),
            getCategories = mockk(relaxed = true),
            getManga = mockk(relaxed = true),
            getChapter = mockk(relaxed = true),
            sourceManager = sources,
            downloadPreferences = DownloadPreferences(store),
            downloader = downloader,
            pendingDeleter = mockk(relaxed = true),
            neiroQueue = queue,
        )

        var isStopped = false

        fun work() = QueueWork(downloader, queue, { isStopped }, {}, { restarts++ })

        suspend fun run() = withTimeout(20.seconds) { work().run() }

        suspend fun add(vararg ids: Long, autoStart: Boolean = true) =
            downloader.queueChapters(manga, ids.map(::chapter), autoStart)

        val states get() = downloader.queueState.value.associate { it.chapter.id to it.status }

        fun status(isRunning: Boolean = false) =
            queue.status(downloader.queueState.value, isRunning, queue.paused.get())
    }

    private fun chapter(id: Long) = Chapter.create().copy(id = id, mangaId = 1, name = "c$id", url = "/c$id")

    private fun download(id: Long) = Download(source, manga, chapter(id))

    /** How often the worker was started from Mihon's start of downloads. */
    private var starts = 0

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        DownloadLocation.isGone = { false }
        DownloadLocation.isMoving = { false }
        mockkObject(DiskUtil)
        every { DiskUtil.getAvailableStorageSpace(any<UniFile>()) } returns -1L
        mockkObject(DownloadWorker.Companion)
        every { DownloadWorker.start(any(), any()) } answers {
            starts++
        }
        every { DownloadWorker.isRunningFlow(any()) } returns flowOf(false)
    }

    @AfterEach
    fun tearDown() {
        scopes.forEach { it.cancel() }
        unmockkObject(DiskUtil, DownloadWorker.Companion)
        DownloadLocation.isGone = { false }
        DownloadLocation.isMoving = { false }
        Dispatchers.resetMain()
    }

    private suspend fun until(condition: () -> Boolean) = withTimeout(10.seconds) {
        while (!condition()) delay(5.milliseconds)
    }

    @Test
    fun `a failed chapter keeps its reason and the others are downloaded, before and after it`() = runBlocking<Unit> {
        val app = App()
        app.add(1, 9, 2) shouldBe true
        app.run() shouldBe Result.success()
        app.states shouldBe mapOf(9L to Download.State.ERROR)
        app.queue.failures.value shouldBe mapOf(9L to "Sold here")
        app.status() shouldBe QueueStatus.Failed
        // A leftover failure is no reason to leave what is queued next
        app.add(3) shouldBe true
        app.run()
        app.states shouldBe mapOf(9L to Download.State.ERROR)
        asked.size shouldBe 1
    }

    @Test
    fun `a failed chapter is tried again only when asked for, where it was`() = runBlocking<Unit> {
        val app = App()
        app.add(7, 8, 9)
        app.run()
        restarts shouldBe 0
        // Library updates, a resume, another order
        repeat(3) { app.run() }
        app.manager.resumeDownloads()
        app.manager.reorderQueue(app.downloader.queueState.value.reversed())
        app.run()
        asked.size shouldBe 3
        app.states.keys.toList() shouldBe listOf(9L, 8, 7)
        app.states.values.toSet() shouldBe setOf(Download.State.ERROR)

        app.manager.retryDownloads(listOf(8))
        app.states.toList() shouldBe
            listOf(9L to Download.State.ERROR, 8L to Download.State.QUEUE, 7L to Download.State.ERROR)
        app.queue.failures.value.keys shouldBe setOf(7L, 9L)
        pages = { throw IOException("Gone") }
        app.run()
        app.queue.failures.value shouldBe mapOf(7L to "Sold here", 8L to "Gone", 9L to "Sold here")
        app.manager.retryDownloads()
        app.states.values.toSet() shouldBe setOf(Download.State.QUEUE)
    }

    @Test
    fun `reasons are still there after a restart, and gone with the chapter`() = runBlocking<Unit> {
        App().run {
            add(9)
            run()
        }
        val app = App(left = listOf(download(9), download(1)))
        app.queue.awaitRestored()
        app.states shouldBe mapOf(9L to Download.State.ERROR, 1L to Download.State.QUEUE)
        app.queue.failures.value.getValue(9) shouldBe "Sold here"
        app.run()
        app.states.keys shouldBe setOf(9L)
        app.downloader.clearQueue()
        until { app.queue.failures.value.isEmpty() }
        app.status() shouldBe QueueStatus.Empty
    }

    @Test
    fun `work started before the queue is restored waits for it`() = runBlocking<Unit> {
        val restoring = CompletableDeferred<Unit>()
        val app = App(left = listOf(download(1))) { restoring.await() }
        val work = async(Dispatchers.Default) { app.run() }
        delay(100.milliseconds)
        restoring.complete(Unit)
        work.await() shouldBe Result.success()
        app.states shouldBe emptyMap()
    }

    @Test
    fun `without a connection the queue waits for it, and goes on`() = runBlocking<Unit> {
        val app = App()
        app.add(1)
        connection = MOBILE
        app.run() shouldBe Result.retry()
        app.states shouldBe mapOf(1L to Download.State.QUEUE)
        app.status() shouldBe QueueStatus.Waiting(QueueWait.WIFI)
        said.last() shouldBe QueueWait.WIFI
        connection = WIFI
        app.run() shouldBe Result.success()
        app.states shouldBe emptyMap()
        said.last() shouldBe null
    }

    @Test
    fun `a chapter running when the connection goes stays queued, and new work waits for the connection`() =
        runBlocking<Unit> {
            pages = { awaitCancellation() }
            val app = App()
            app.add(9)
            val work = async(Dispatchers.Default) { app.run() }
            until { asked.size == 1 }
            app.status(isRunning = true) shouldBe QueueStatus.Running
            connection = NONE
            work.await() shouldBe Result.success()
            app.states shouldBe mapOf(9L to Download.State.QUEUE)
            app.queue.failures.value shouldBe emptyMap()
            restarts shouldBe 1
        }

    @Test
    fun `a chapter that fails for want of a connection isn't to blame`() = runBlocking<Unit> {
        pages = {
            connection = NONE
            throw IOException("Unable to resolve host")
        }
        val app = App()
        app.add(9)
        app.run()
        app.states shouldBe mapOf(9L to Download.State.QUEUE)
        app.queue.failures.value shouldBe emptyMap()
        restarts shouldBe 1
    }

    @Test
    fun `the user's pause holds until resumed, also after a restart, whatever is queued`() = runBlocking<Unit> {
        val app = App()
        app.add(1, autoStart = false)
        app.manager.pauseDownloads()
        app.manager.downloadChapters(manga, listOf(chapter(2)))
        app.manager.startDownloads()
        app.manager.goOn()
        starts shouldBe 0
        val again = App(left = listOf(download(1)))
        again.manager.goOn()
        again.run() shouldBe Result.success()
        again.states shouldBe mapOf(1L to Download.State.QUEUE)
        again.status() shouldBe QueueStatus.Paused
        starts shouldBe 0
        again.manager.resumeDownloads()
        starts shouldBe 1
        again.run()
        again.states shouldBe emptyMap()
    }

    @Test
    fun `a pause ends with its queue`() = runBlocking<Unit> {
        val app = App()
        app.add(1, autoStart = false)
        app.manager.pauseDownloads()
        app.manager.clearQueue()
        until { !app.queue.paused.get() }
        app.manager.pauseDownloads()
        app.queue.paused.get() shouldBe false
    }

    @Test
    fun `what was queued and not started goes on, a queue with nothing to do isn't started`() = runBlocking<Unit> {
        val app = App()
        app.manager.goOn()
        starts shouldBe 0
        app.add(1, autoStart = false)
        app.manager.goOn()
        starts shouldBe 1
    }

    @Test
    fun `ended by the system, the chapter stays queued`() = runBlocking<Unit> {
        pages = { awaitCancellation() }
        val app = App()
        app.add(9)
        val work = async(Dispatchers.Default) { app.work().run() }
        until { asked.size == 1 }
        app.isStopped = true
        work.cancelAndJoin()
        app.downloader.isRunning shouldBe false
        app.states shouldBe mapOf(9L to Download.State.QUEUE)
        app.status() shouldBe QueueStatus.Waiting(QueueWait.SYSTEM)
    }

    @Test
    fun `work that replaces another keeps its downloader running`() = runBlocking<Unit> {
        pages = { awaitCancellation() }
        val app = App()
        app.add(9)
        var isReplaced = false
        val first = async(Dispatchers.Default) {
            QueueWork(app.downloader, app.queue, { isReplaced }, {}, { restarts++ }).run()
        }
        until { asked.size == 1 }
        val next = async(Dispatchers.Default) { app.work().run() }
        delay(200.milliseconds)
        next.isActive shouldBe true
        isReplaced = true
        first.cancelAndJoin()
        app.downloader.isRunning shouldBe true
        next.isActive shouldBe true
        app.manager.pauseDownloads()
        withTimeout(5.seconds) { next.await() }
        restarts shouldBe 0
    }

    @Test
    fun `an error outside the pages fails its chapter only`() = runBlocking<Unit> {
        every { folder.findFile(match { it.startsWith("c9") }) } throws IOException("No such folder")
        val app = App()
        app.add(9, 1)
        app.run()
        app.states shouldBe mapOf(9L to Download.State.ERROR)
        app.queue.failures.value.getValue(9) shouldBe "No such folder"
    }

    @Test
    fun `without space the whole queue waits, and says so after a restart`() = runBlocking<Unit> {
        every { DiskUtil.getAvailableStorageSpace(any<UniFile>()) } returns 1L
        val app = App()
        app.add(1, 9)
        app.run() shouldBe Result.success()
        restarts shouldBe 0
        app.states.values.toSet() shouldBe setOf(Download.State.QUEUE)
        val again = App(left = listOf(download(1)))
        again.queue.awaitRestored()
        again.status() shouldBe QueueStatus.Waiting(QueueWait.SPACE)
        every { DiskUtil.getAvailableStorageSpace(any<UniFile>()) } returns -1L
        again.run() shouldBe Result.success()
        again.states shouldBe emptyMap()
    }

    @Test
    fun `asked for a download that has to wait it says why, once for each reason`() = runBlocking<Unit> {
        val app = App()
        connection = MOBILE
        app.manager.downloadChapters(manga, listOf(chapter(1)), isAsked = false)
        messages shouldBe emptyList()
        app.manager.downloadChapters(manga, listOf(chapter(2)))
        app.manager.downloadChapters(manga, listOf(chapter(3)))
        messages shouldBe listOf(MR.strings.neiro_updates_wait_wifi)
        app.queue.paused.set(true)
        app.manager.downloadChapters(manga, listOf(chapter(9)))
        messages.last() shouldBe MR.strings.neiro_queue_paused
        app.queue.paused.set(false)
        connection = WIFI
        app.run()
        messages.size shouldBe 2
        connection = MOBILE
        app.manager.downloadChapters(manga, listOf(chapter(10)))
        messages.last() shouldBe MR.strings.neiro_updates_wait_wifi
        app.queue.seen(true)
        app.queue.paused.set(true)
        app.manager.downloadChapters(manga, listOf(chapter(11)))
        messages.size shouldBe 3
    }

    @Test
    fun `during the move of the downloads nothing is downloaded`() = runBlocking<Unit> {
        val app = App()
        app.add(1)
        DownloadLocation.isMoving = { true }
        app.run() shouldBe Result.success()
        app.states shouldBe mapOf(1L to Download.State.QUEUE)
        app.status() shouldBe QueueStatus.Waiting(QueueWait.MOVE)
        isMoveStuck = true
        app.status() shouldBe QueueStatus.Waiting(QueueWait.MOVE_STUCK)
        DownloadLocation.isMoving = { false }
        app.run()
        app.states shouldBe emptyMap()
    }

    @Test
    fun `mobile data is for the chapters queued then, the others wait for Wi-Fi`() = runBlocking<Unit> {
        connection = MOBILE
        val app = App()
        app.add(1)
        app.manager.useMobileData()
        starts shouldBe 1
        app.add(2)
        app.run() shouldBe Result.success()
        app.states shouldBe mapOf(2L to Download.State.QUEUE)
        app.status() shouldBe QueueStatus.Waiting(QueueWait.WIFI)
        app.queue.mobileData.value shouldBe emptySet()
        restarts shouldBe 1
        app.run() shouldBe Result.retry()
        app.states shouldBe mapOf(2L to Download.State.QUEUE)
    }

    @Test
    fun `one chapter over mobile data goes first and alone, until it's stopped`() = runBlocking<Unit> {
        pages = { awaitCancellation() }
        connection = MOBILE
        val app = App()
        app.add(1, 9)
        app.manager.useMobileData(9)
        app.states.keys.toList() shouldBe listOf(9L, 1)
        val work = async(Dispatchers.Default) { app.run() }
        until { asked.size == 1 }
        app.status(isRunning = true) shouldBe QueueStatus.MobileData
        app.states.size shouldBe 2
        app.manager.stopMobileData()
        work.await()
        app.status() shouldBe QueueStatus.Waiting(QueueWait.WIFI)
        app.states shouldBe mapOf(9L to Download.State.QUEUE, 1L to Download.State.QUEUE)
        restarts shouldBe 1
    }

    @Test
    fun `with Wi-Fi back the rest goes on, and mobile data isn't used after it`() = runBlocking<Unit> {
        pages = { awaitCancellation() }
        connection = MOBILE
        val app = App()
        app.add(8, 9)
        app.manager.useMobileData(9)
        app.add(1)
        val work = async(Dispatchers.Default) { app.run() }
        until { asked.size == 1 }
        connection = WIFI
        until { 1L !in app.states || asked.size > 1 }
        app.status(isRunning = true) shouldBe QueueStatus.Running
        app.queue.mobileData.value shouldBe emptySet()
        connection = MOBILE
        work.await()
        app.status() shouldBe QueueStatus.Waiting(QueueWait.WIFI)
    }

    @Test
    fun `mobile data ends with Wi-Fi while nothing runs too`() = runBlocking<Unit> {
        connection = MOBILE
        val app = App()
        app.add(1, autoStart = false)
        app.manager.useMobileData()
        until { connectionChanges.subscriptionCount.value == 1 }
        connection = WIFI
        connectionChanges.emit(Unit)
        until { app.queue.mobileData.value.isEmpty() }
    }

    @Test
    fun `the first wait that is so is said`() = runBlocking<Unit> {
        val app = App()
        app.add(1)
        app.status(isRunning = true) shouldBe QueueStatus.Running
        app.status() shouldBe QueueStatus.Waiting(QueueWait.SYSTEM)
        mockkObject(LibraryUpdateProgress)
        every { LibraryUpdateProgress.progress } returns MutableStateFlow(mapOf(0L to 0.5f))
        app.status() shouldBe QueueStatus.Queued
        unmockkObject(LibraryUpdateProgress)
        connection = MOBILE
        app.status(isRunning = true) shouldBe QueueStatus.Waiting(QueueWait.WIFI)
        connection = NONE
        app.status() shouldBe QueueStatus.Waiting(QueueWait.NETWORK)
        DownloadLocation.isMoving = { true }
        app.status() shouldBe QueueStatus.Waiting(QueueWait.MOVE)
        DownloadLocation.isGone = { true }
        app.status() shouldBe QueueStatus.Waiting(QueueWait.FOLDER)
        app.manager.pauseDownloads()
        app.status() shouldBe QueueStatus.Paused
    }

    @Test
    fun `a connection lost for a moment isn't said, nor the start of the work`() = runTest {
        val app = App()
        val seen = ArrayList<QueueStatus>()
        app.queue.settled(
            flow {
                emit(QueueStatus.Waiting(QueueWait.SYSTEM))
                delay(1.seconds)
                emit(QueueStatus.Running)
                delay(1.seconds)
                emit(QueueStatus.Waiting(QueueWait.NETWORK))
                delay(100.milliseconds)
                emit(QueueStatus.Running)
                delay(1.seconds)
                emit(QueueStatus.Waiting(QueueWait.NETWORK))
                delay(1.seconds)
            },
        ).distinctUntilChanged().toList(seen)
        seen shouldBe listOf(QueueStatus.Running, QueueStatus.Waiting(QueueWait.NETWORK))
    }

    private companion object {
        val WIFI = NetworkState(isConnected = true, isValidated = true, isWifi = true)
        val MOBILE = WIFI.copy(isWifi = false)
        val NONE = NetworkState(isConnected = false, isValidated = false, isWifi = false)
    }
}
