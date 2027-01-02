package neiro.downloads

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ListenableWorker.Result
import androidx.work.WorkInfo
import com.hippo.unifile.UniFile
import dev.icerock.moko.resources.StringResource
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.data.download.DownloadNotifier
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.data.download.DownloadStore
import eu.kanade.tachiyomi.data.download.DownloadWorker
import eu.kanade.tachiyomi.data.download.Downloader
import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.util.storage.DiskUtil
import eu.kanade.tachiyomi.util.system.NetworkState
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.spyk
import io.mockk.unmockkObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.TimeZoneContext
import neiro.library.LibraryUpdateProgress
import neiro.library.LockedDownloads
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
import java.io.EOFException
import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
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
    private val provider = spyk(DownloadProvider(mockk(), mockk(), LibraryPreferences(store), mockk())) {
        coEvery { getMangaDir(any(), any()) } returns kotlin.Result.success(folder)
    }
    private val chapterFiles = mockk<ChapterFiles> {
        coEvery { stored(any(), any(), any()) } returns emptySet()
        coEvery { expect(any()) } answers { firstArg<Download>().chapter.name }
    }

    /** On Wi-Fi, with downloads for Wi-Fi only, as is the default. */
    private var connection = WIFI

    /** Those the phone has besides. */
    private var others = emptyList<NetworkState>()
    private val connectionChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val said = CopyOnWriteArrayList<QueueWait?>()
    private val messages = CopyOnWriteArrayList<StringResource>()
    private var restarts = 0

    private var isGone = false
    private var isMoving = false
    private val move = MutableStateFlow<MoveState?>(null)
    private val location = mockk<DownloadLocation> {
        every { isGone() } answers { isGone }
        every { isMoving() } answers { isMoving }
        every { freeSpace() } answers { free }
        every { changes() } returns flowOf(Unit)
    }

    /** Which connection it is, and what the system finds when it looks at it again. */
    @Volatile
    private var network = "Wi-Fi"
    private var onCheck: () -> Unit = {}

    @Volatile
    private var free: Long? = null

    private inner class App(
        left: List<Download> = emptyList(),
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
        restoring: suspend () -> Unit = {},
    ) {
        val scope = CoroutineScope(SupervisorJob() + dispatcher).also { scopes += it }
        private val folderRequest: FolderRequest = FolderRequest(
            context = mockk(relaxed = true),
            location = location,
            preferences = mockk(),
            downloadCache = mockk(),
            startFolder = { null },
            downloadManager = lazy { manager },
            downloadQueue = lazy { queue },
            ownDownloads = lazy { error("No folder is picked") },
        )
        val queue: DownloadQueue = DownloadQueue(
            mockk(relaxed = true),
            DownloadPreferences(store),
            location,
            folderRequest,
            lazy { mockk { every { state } returns move } },
            store,
        ).also {
            it.connection = { connection }
            it.connections = { others + connection }
            it.connectionChanges = { connectionChanges }
            it.activeNetwork = { network }
            it.checkConnection = { onCheck() }
            it.lookTime = 10.milliseconds
            it.checkTime = 30.milliseconds
            it.settleTime = 30.milliseconds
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
            chapterCache = mockk(relaxed = true) { coEvery { openImage(any()) } returns null },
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
            chapterFiles = chapterFiles,
            timeZoneContext = TimeZoneContext.System,
        )
        val manager: DownloadManager = DownloadManager(
            context = mockk(relaxed = true),
            provider = provider,
            cache = mockk(relaxed = true),
            getCategories = mockk(relaxed = true),
            getManga = mockk { coEvery { await(any()) } returns manga },
            getChapter = mockk(relaxed = true),
            sourceManager = sources,
            downloadPreferences = DownloadPreferences(store),
            downloader = downloader,
            pendingDeleter = mockk(relaxed = true),
            neiroQueue = queue,
            seriesFiles = mockk(),
            neiroLocation = location,
            folderRequest = folderRequest,
        )

        var isStopped = false
        var stop = QueueWork.End.REPLACED

        fun work(isForWifi: Boolean = true) =
            QueueWork(downloader, queue, { isStopped }, { stop }, {}, { restarts++ }, isForWifi)

        suspend fun run(isForWifi: Boolean = true) = withTimeout(20.seconds) { work(isForWifi).run() }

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
        // What still runs would go on with the main thread gone, or with the next test's
        runBlocking { withTimeout(5.seconds) { scopes.forEach { it.coroutineContext.job.cancelAndJoin() } } }
        Dispatchers.resetMain()
    }

    private suspend fun until(condition: () -> Boolean) = withTimeout(10.seconds) {
        while (!condition()) delay(1.milliseconds)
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
    fun `the downloader ends when its last chapter fails, also when it sees that before the chapter's job ends`() =
        runBlocking<Unit> {
            // Unconfined: the downloader looks at the queue, and cancels the source's job, from within `status = ERROR`
            val app = App(dispatcher = Dispatchers.Unconfined)
            app.add(9)
            app.run() shouldBe Result.success()
            app.downloader.isRunning shouldBe false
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
        val work = async(Dispatchers.Default, CoroutineStart.UNDISPATCHED) { app.run() }
        work.isActive shouldBe true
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
    fun `an error the system hasn't seen the cause of yet isn't the chapter's`() = runBlocking<Unit> {
        pages = { throw IOException("Failed", UnknownHostException("host")) }
        // The router lost the internet: the system finds out once it looks
        onCheck = { connection = NONE }
        val app = App()
        app.add(8, 9)
        app.queue.checkTime = 5.seconds
        app.run() shouldBe Result.success()
        app.states shouldBe mapOf(8L to Download.State.QUEUE, 9L to Download.State.QUEUE)
        app.queue.failures.value shouldBe emptyMap()
        asked.size shouldBe 1
        restarts shouldBe 1
    }

    @Test
    fun `a chapter is tried again when the connection broke or changed, however often`() = runBlocking<Unit> {
        connection = MOBILE
        DownloadPreferences(store).downloadOnlyOverWifi.set(false)
        val app = App()
        app.add(9)
        pages = {
            when (asked.size) {
                1 -> throw SocketException("Software caused connection abort")

                2 -> {
                    network = "Mobile"
                    throw IOException("stream", EOFException())
                }

                // Not said to be of the connection
                3 -> {
                    network = "Wi-Fi again"
                    throw IllegalStateException("Couldn't read it")
                }

                else -> throw IOException("Sold here")
            }
        }
        app.run()
        asked.size shouldBe 4
        app.queue.failures.value shouldBe mapOf(9L to "Sold here")
    }

    @Test
    fun `a site that is down fails its chapter with the second try`() = runBlocking<Unit> {
        pages = { throw SocketTimeoutException("timeout") }
        val app = App()
        app.add(9, 1)
        app.run()
        asked.size shouldBe 2
        app.states shouldBe mapOf(9L to Download.State.ERROR)
        app.queue.failures.value shouldBe mapOf(9L to "timeout")
    }

    @Test
    fun `after a wait the pages are asked for again, as their addresses may be old`() = runBlocking<Unit> {
        val chapter = download(9)
        val app = App(left = listOf(chapter))
        app.queue.awaitRestored()
        chapter.pages = listOf(Page(0, "", "old"))
        coEvery { source.getImage(any(), any()) } throws IOException("Forbidden")
        pages = { throw IOException("Sold here") }
        app.run()
        asked.size shouldBe 1
    }

    @Test
    fun `work is tried again at even intervals, and says whether it is for Wi-Fi`() {
        unmockkObject(DownloadWorker.Companion)
        val queue = mockk<DownloadQueue> { every { constraints(any()) } returns Constraints.NONE }
        every { queue.needsWifi } returns true
        val forWifi = DownloadWorker.request(queue)
        // Doubled, ten lost connections in ten minutes are a wait of over four hours
        forWifi.workSpec.backoffPolicy shouldBe BackoffPolicy.LINEAR
        forWifi.workSpec.backoffDelayDuration shouldBe 30_000
        every { queue.needsWifi } returns false
        (forWifi.tags - DownloadWorker.request(queue).tags).size shouldBe 1
    }

    @Test
    fun `work made for mobile data is made anew once that is over, to start with Wi-Fi`() = runBlocking<Unit> {
        connection = MOBILE
        // The process and the permission are gone, the work isn't
        val app = App(left = listOf(download(1)))
        app.run(isForWifi = false) shouldBe Result.success()
        restarts shouldBe 1
        app.states shouldBe mapOf(1L to Download.State.QUEUE)
        // The new work tries again by itself, less and less often, should the system see Wi-Fi where there is none
        app.run(isForWifi = true) shouldBe Result.retry()
        restarts shouldBe 1
    }

    @Test
    fun `a pause or a move while the worker starts isn't missed`() = runBlocking<Unit> {
        val app = App()
        app.add(1, 9)
        QueueWork(app.downloader, app.queue, {
            false
        }, { QueueWork.End.REPLACED }, {}, { restarts++ }, true).let { work ->
            // As the worker looks at the connection, after it saw no pause
            app.queue.connection = {
                app.queue.paused.set(true)
                connection
            }
            withTimeout(5.seconds) { work.run() } shouldBe Result.success()
        }
        app.states shouldBe mapOf(1L to Download.State.QUEUE, 9L to Download.State.QUEUE)
        app.queue.connection = { connection }
        app.queue.paused.set(false)

        app.queue.connection = {
            isMoving = true
            connection
        }
        app.run() shouldBe Result.success()
        app.states.size shouldBe 2
        app.status() shouldBe QueueStatus.Waiting(QueueWait.MOVE)
        restarts shouldBe 0
        asked.size shouldBe 0
    }

    @Test
    fun `cancel, pause and resume from a notification wait for the queue to be restored`() = runBlocking<Unit> {
        suspend fun started(action: suspend (DownloadManager) -> Unit): App {
            val restoring = CompletableDeferred<Unit>()
            val app = App(left = listOf(download(1))) { restoring.await() }
            val tapped = async(Dispatchers.Default, CoroutineStart.UNDISPATCHED) { action(app.manager) }
            tapped.isActive shouldBe true
            restoring.complete(Unit)
            withTimeout(5.seconds) { tapped.await() }
            return app
        }
        started { it.clearQueue() }.states shouldBe emptyMap()
        started { it.pauseDownloads() }.status() shouldBe QueueStatus.Paused
        connection = MOBILE
        said.clear()
        started { it.resumeDownloads() }.status() shouldBe QueueStatus.Waiting(QueueWait.WIFI)
        // Takes the place of what said that it is paused
        said.toList() shouldBe listOf(QueueWait.WIFI)
    }

    @Test
    fun `a chapter that is read stays in the queue when it is paused or it failed`() = runBlocking<Unit> {
        val app = App()
        app.add(1, 9)
        fun stays(id: Long) = app.manager.staysQueued(app.manager.getQueuedDownloadOrNull(id)!!)
        stays(1) shouldBe false
        app.manager.pauseDownloads()
        stays(1) shouldBe true
        app.manager.resumeDownloads()
        app.run()
        stays(9) shouldBe true
    }

    @Test
    fun `a chapter added as the last one finishes is started`() = runBlocking<Unit> {
        pages = { awaitCancellation() }
        val app = App()
        app.add(9)
        val work = async(Dispatchers.Default) { app.run() }
        until { asked.size == 1 }
        // The last one goes while the folder is searched for the next
        coEvery { chapterFiles.stored(any(), any(), any()) } coAnswers {
            app.manager.cancelQueuedDownloads(app.downloader.queueState.value)
            work.await()
            emptySet()
        }
        app.add(1) shouldBe true
    }

    @Test
    fun `space that runs out in the middle of a chapter holds the queue`() = runBlocking<Unit> {
        pages = {
            free = 1_000
            throw IOException("No space left on device")
        }
        val app = App()
        app.add(8, 9)
        app.run() shouldBe Result.success()
        app.states.values.toSet() shouldBe setOf(Download.State.QUEUE)
        app.queue.failures.value shouldBe emptyMap()
        app.status() shouldBe QueueStatus.Waiting(QueueWait.SPACE)
        asked.size shouldBe 1
        // Seen before the next try, also in a folder where Mihon can't look
        app.run()
        asked.size shouldBe 1
    }

    @Test
    fun `the queue goes on each time the app comes to the front`() = runBlocking<Unit> {
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this)
        }
        var goneOn = 0
        val isUpdating = MutableStateFlow(false)
        val host = launch(Dispatchers.Main) { goOnInFront(owner.lifecycle, flowOf(true), isUpdating) { goneOn++ } }
        owner.lifecycle.currentState = Lifecycle.State.CREATED
        goneOn shouldBe 0
        repeat(2) {
            owner.lifecycle.currentState = Lifecycle.State.RESUMED
            owner.lifecycle.currentState = Lifecycle.State.CREATED
        }
        until { goneOn == 2 }
        // As the system says for a moment after an update that ended with the app
        isUpdating.value = true
        owner.lifecycle.currentState = Lifecycle.State.RESUMED
        goneOn shouldBe 2
        isUpdating.value = false
        until { goneOn == 3 }
        host.cancel()
    }

    @Test
    fun `a chapter removed as it fails leaves no reason behind`() = runBlocking<Unit> {
        val app = App()
        app.queue.awaitRestored()
        shouldThrow<CancellationException> { app.queue.failed(download(9), IOException("Sold here")) }
        app.queue.failures.value shouldBe emptyMap()
    }

    @Test
    fun `the downloader ends with a series whose downloads are deleted`() = runBlocking<Unit> {
        pages = { awaitCancellation() }
        val app = App()
        app.add(9)
        val work = async(Dispatchers.Default) { app.run() }
        until { asked.size == 1 }
        app.downloader.removeFromQueue(manga)
        withTimeout(5.seconds) { work.await() } shouldBe Result.success()
        app.downloader.isRunning shouldBe false
    }

    @Test
    fun `a chapter stopped while it is downloaded is queued, not failed without a reason`() = runBlocking<Unit> {
        pages = { awaitCancellation() }
        val app = App()
        app.add(9)
        app.downloader.start()
        until { asked.size == 1 }
        app.downloader.queueState.value.single().status = Download.State.DOWNLOADING
        app.downloader.stop()
        app.states shouldBe mapOf(9L to Download.State.QUEUE)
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
    fun `a pause with only failed chapters left ends when others join`() = runBlocking<Unit> {
        val app = App()
        app.add(9, autoStart = false)
        app.manager.pauseDownloads()
        app.add(8, autoStart = false)
        app.queue.paused.get() shouldBe true
        app.downloader.queueState.value.forEach { it.status = Download.State.ERROR }
        app.add(7, autoStart = false)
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

    /** The queue after the system ended its work. */
    private suspend fun ended(stop: QueueWork.End): App = coroutineScope {
        pages = { awaitCancellation() }
        asked.clear()
        said.clear()
        val app = App()
        app.add(9)
        val work = async(Dispatchers.Default) { app.work().run() }
        until { asked.size == 1 }
        app.isStopped = true
        app.stop = stop
        work.cancelAndJoin()
        app
    }

    @Test
    fun `Android stopped the work only when it says so, not with its connection`() = runBlocking<Unit> {
        ended(QueueWork.End.CONNECTION).queue.held shouldBe QueueWait.WIFI
        said.last() shouldBe QueueWait.WIFI
        DownloadPreferences(store).downloadOnlyOverWifi.set(false)
        ended(QueueWork.End.CONNECTION).queue.held shouldBe QueueWait.NETWORK
        // Made anew, or it would wait half a minute with the connection back
        restarts shouldBe 2
        ended(QueueWork.End.ANDROID).queue.held shouldBe QueueWait.SYSTEM
        restarts shouldBe 2
        val _ = ended(QueueWork.End.REPLACED)
        restarts shouldBe 2
        suspend fun stop(reason: Int, isCurrent: Boolean = true) = QueueWork.endOf(reason) { isCurrent }
        stop(WorkInfo.STOP_REASON_CONSTRAINT_CONNECTIVITY) shouldBe QueueWork.End.CONNECTION
        stop(WorkInfo.STOP_REASON_UNKNOWN) shouldBe QueueWork.End.CONNECTION
        stop(WorkInfo.STOP_REASON_UNKNOWN, isCurrent = false) shouldBe QueueWork.End.REPLACED
        stop(WorkInfo.STOP_REASON_CANCELLED_BY_APP, isCurrent = false) shouldBe QueueWork.End.REPLACED
        stop(WorkInfo.STOP_REASON_TIMEOUT) shouldBe QueueWork.End.ANDROID
        stop(WorkInfo.STOP_REASON_QUOTA) shouldBe QueueWork.End.ANDROID
    }

    @Test
    fun `work ended with its connection is made anew, whoever saw that first`() = runBlocking<Unit> {
        val app = App()
        app.add(9)
        // The chapter, which stops the downloader for it
        pages = {
            connection = NONE
            app.stop = QueueWork.End.CONNECTION
            app.isStopped = true
            throw IOException("Unable to resolve host")
        }
        app.run() shouldBe Result.success()
        app.queue.held shouldBe QueueWait.NETWORK
        restarts shouldBe 1
        // Before the work had begun
        connection = WIFI
        app.run()
        restarts shouldBe 2
        app.stop = QueueWork.End.REPLACED
        app.run()
        restarts shouldBe 2
    }

    @Test
    fun `work started with a connection that is about to go is made anew, and one that comes is taken`() =
        runBlocking<Unit> {
            val app = App()
            app.add(9)
            app.queue.settleTime = 10.seconds
            connection = NONE
            app.stop = QueueWork.End.CONNECTION
            // Up to its wait for the connection
            val work = async(Dispatchers.Default, CoroutineStart.UNDISPATCHED) { app.work().run() }
            work.isActive shouldBe true
            app.isStopped = true
            work.cancelAndJoin()
            restarts shouldBe 1
            app.isStopped = false
            app.queue.settleTime = 1.seconds
            val next = async(Dispatchers.Default, CoroutineStart.UNDISPATCHED) { app.run() }
            connection = WIFI
            next.await() shouldBe Result.success()
            asked.size shouldBe 1
        }

    @Test
    fun `work ended as it saw that the connection was lost is made anew`() = runBlocking<Unit> {
        pages = { awaitCancellation() }
        val app = App()
        app.add(9)
        app.stop = QueueWork.End.CONNECTION
        val work = async(Dispatchers.Default) { app.work().run() }
        until { asked.size == 1 }
        // From within the hold, after which nothing of a cancelled worker runs
        app.queue.say = {
            if (it != null) {
                app.isStopped = true
                work.cancel()
            }
        }
        connection = MOBILE
        work.join()
        app.queue.held shouldBe QueueWait.WIFI
        restarts shouldBe 1
    }

    @Test
    fun `it waits for Wi-Fi with only mobile data there, also while Android keeps that from the app`() =
        runBlocking<Unit> {
            val app = App()
            app.add(1)
            connection = NONE
            app.status() shouldBe QueueStatus.Waiting(QueueWait.NETWORK)
            others = listOf(MOBILE)
            app.status() shouldBe QueueStatus.Waiting(QueueWait.WIFI)
            app.manager.startDownloads()
            said.last() shouldBe QueueWait.WIFI
            DownloadPreferences(store).downloadOnlyOverWifi.set(false)
            app.status() shouldBe QueueStatus.Waiting(QueueWait.NETWORK)
        }

    @Test
    fun `work that was replaced before it began doesn't stop the one in its place`() = runBlocking<Unit> {
        pages = { awaitCancellation() }
        val app = App()
        app.add(9)
        val next = async(Dispatchers.Default) { app.work().run() }
        until { asked.size == 1 }
        val late = QueueWork(app.downloader, app.queue, { true }, { QueueWork.End.REPLACED }, {}, { restarts++ }, true)
        withTimeout(5.seconds) { late.run() } shouldBe Result.success()
        app.downloader.isRunning shouldBe true
        next.isActive shouldBe true
        app.manager.pauseDownloads()
        withTimeout(5.seconds) { next.await() }
    }

    @Test
    fun `what failed is still asked for once the queue is restored, unless nothing did`() = runBlocking<Unit> {
        App().run {
            add(9)
            run()
        }
        for (left in listOf(listOf(download(9)), emptyList())) {
            val restoring = CompletableDeferred<Unit>()
            val app = App(left = left) { restoring.await() }
            val manager = mockk<DownloadManager>(relaxed = true) {
                every { queueState } returns app.downloader.queueState
            }
            val sights = QueueSights(manager, app.queue, LockedDownloads(manager), app.scope)
            sights.failedAsked.value = true
            val dropped = async(Dispatchers.Default, CoroutineStart.UNDISPATCHED) { sights.dropFailedAsked() }
            sights.failedAsked.value shouldBe true
            restoring.complete(Unit)
            dropped.await()
            sights.failedAsked.value shouldBe left.isNotEmpty()
        }
    }

    @Test
    fun `ended by the system, the chapter stays queued`() = runBlocking<Unit> {
        pages = { awaitCancellation() }
        val app = App()
        app.add(9)
        val work = async(Dispatchers.Default) { app.work().run() }
        until { asked.size == 1 }
        app.isStopped = true
        app.stop = QueueWork.End.ANDROID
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
            QueueWork(app.downloader, app.queue, {
                isReplaced
            }, { QueueWork.End.REPLACED }, {}, { restarts++ }, true).run()
        }
        until { asked.size == 1 }
        val hasBegun = CompletableDeferred<Unit>()
        val next = async(Dispatchers.Default) {
            QueueWork(
                app.downloader,
                app.queue,
                { false },
                { QueueWork.End.REPLACED },
                { hasBegun.complete(Unit) },
                { restarts++ },
                true,
            ).run()
        }
        withTimeout(5.seconds) { hasBegun.await() }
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
        messages.last() shouldBe MR.strings.download_notifier_download_paused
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
        isMoving = true
        app.run() shouldBe Result.success()
        app.states shouldBe mapOf(1L to Download.State.QUEUE)
        app.status() shouldBe QueueStatus.Waiting(QueueWait.MOVE)
        move.value = MoveState.Stuck(null)
        app.status() shouldBe QueueStatus.Waiting(QueueWait.MOVE_STUCK)
        isMoving = false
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
        isMoving = true
        app.status() shouldBe QueueStatus.Waiting(QueueWait.MOVE)
        isGone = true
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
                delay(10.seconds)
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
