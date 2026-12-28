package neiro.downloads

import android.content.Context
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.lifecycle.DefaultLifecycleObserver
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.data.download.DownloadCache
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.util.system.workManager
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
import kotlin.random.Random
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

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
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Mihon's storage follows the folder picked. */
    private lateinit var storageFollows: Job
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
        follow()
    }

    private fun follow() {
        storageFollows = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            preferences.baseStorageDirectory.changes().drop(1).collect { changes.emit(Unit) }
        }
    }

    private fun folder(path: String): UniFile = mockk {
        every { exists() } returns (path in reachable)
        every { createDirectory("downloads") } returns mockk {
            every { uri } returns mockk { every { this@mockk.toString() } returns "$path/downloads" }
        }
    }

    @AfterEach
    fun tearDown() {
        scope.cancel()
        DownloadLocation.graph = graphBefore
        DownloadLocation.isGone = { false }
        unmockkObject(OwnDownloadsWorker.Companion)
        unmockkStatic("eu.kanade.tachiyomi.util.system.WorkManagerExtensionsKt")
        unmockkStatic(UniFile::class)
        unmockkStatic(Uri::class)
    }

    /** As the picker does ([DownloadLocation.picking]). */
    private fun pick(folder: String) = ownDownloads.pick(folder)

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
        coVerify { manager.holdForMove() }
        coVerify(exactly = 0) { manager.pauseDownloads() }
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
    fun `stopped or failed after the switch, the queue goes on all the same`() {
        pick("/card")
        preferences.downloadsMove.set(DownloadsMove.CLEARING)
        run()
        coVerify(exactly = 1) { manager.goOn() }
        every { cache.invalidateCache() } throws IllegalStateException()
        pick("/usb")
        reachable += "/usb"
        run()
        preferences.isMoving shouldBe false
        coVerify(exactly = 2) { manager.goOn() }
    }

    @Test
    fun `called off, the app has no folder again and its downloads are where they were`() {
        storage.syncFails = { true }
        pick("/card")
        run()
        ownDownloads.cancel()
        move shouldBe DownloadsMove.BACK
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

    /** All that was copied to /card, and the app's own not deleted yet. */
    private fun clearing() {
        val close = openReader()
        pick("/card")
        run()
        move shouldBe DownloadsMove.CLEARING
        close()
    }

    /** What closes it again. */
    private fun openReader(): () -> Unit {
        val observer = slot<DefaultLifecycleObserver>()
        val activity = mockk<ComponentActivity> {
            every { lifecycle } returns mockk { every { addObserver(capture(observer)) } returns Unit }
            every { isChangingConfigurations } returns true
        }
        OwnDownloads.readerOpened(activity)
        return { observer.captured.onDestroy(activity) }
    }

    private fun gone(folder: String) {
        reachable -= folder
        storage.failList["$folder/downloads"] = Int.MAX_VALUE
    }

    @Test
    fun `with the folder gone before the app's own went, the next one gets them`() {
        clearing()
        gone("/card")
        run()
        at("/app") shouldBe listOf("one")
        restart()
        reachable += "/usb"
        pick("/usb")
        run()
        move shouldBe DownloadsMove.NONE
        at("/usb") shouldBe listOf("one")
        at("/app") shouldBe emptyList()
    }

    @Test
    fun `called off right after another folder was picked, that one's chapters stay and the first one's copies go`() {
        storage.putFolder("/app/downloads/Src/One", "Ch 2", mapOf("002.jpg" to "two".toByteArray()))
        storage.syncFails = { it == "002.jpg" }
        pick("/card")
        run()
        ("one" in at("/card")) shouldBe true
        reachable += "/usb"
        storage.putFolder("/usb/downloads/Src/One", "Ch 1", mapOf("001.jpg" to "one".toByteArray()))
        pick("/usb")
        ownDownloads.cancel()
        run()
        move shouldBe DownloadsMove.NONE
        preferences.hasFolder shouldBe false
        at("/usb") shouldBe listOf("one")
        at("/card").filter { it == "one" } shouldBe emptyList()
        at("/app") shouldBe listOf("one", "two")
    }

    /** One of two chapters is in /card, the other can't be written. */
    private fun halfway() {
        storage.putFolder("/app/downloads/Src/One", "Ch 2", mapOf("002.jpg" to "two".toByteArray()))
        storage.syncFails = { it == "002.jpg" }
        pick("/card")
        run()
        storage.syncFails = { false }
        ("one" in at("/card")) shouldBe true
    }

    @Test
    fun `gone halfway, another folder can be picked`() {
        halfway()
        gone("/card")
        run()
        reachable += "/usb"
        pick("/usb")
        run()
        ownDownloads.state.value shouldBe null
        move shouldBe DownloadsMove.NONE
        at("/usb") shouldBe listOf("one", "two")
        at("/app") shouldBe emptyList()
    }

    @Test
    fun `gone halfway, it can be called off, and another folder picked later`() {
        halfway()
        gone("/card")
        ownDownloads.cancel()
        run()
        move shouldBe DownloadsMove.NONE
        preferences.hasFolder shouldBe false
        at("/app") shouldBe listOf("one", "two")
        reachable += "/usb"
        pick("/usb")
        run()
        at("/usb") shouldBe listOf("one", "two")
    }

    @Test
    fun `a folder picked while the last one is being forgotten gets the downloads`() = runBlocking<Unit> {
        storageFollows.cancelAndJoin()
        pick("/card")
        ownDownloads.cancel()
        val forgetting = launch(Dispatchers.Default) { ownDownloads.run() }
        withTimeout(5.seconds) { while (preferences.hasFolder) delay(5.milliseconds) }
        delay(50.milliseconds)
        reachable += "/usb"
        pick("/usb")
        while (forgetting.isActive) {
            changes.emit(Unit)
            delay(5.milliseconds)
        }
        move shouldBe DownloadsMove.COPYING
        ownDownloads.run()
        at("/usb") shouldBe listOf("one")
        at("/app") shouldBe emptyList()
    }

    /** Picks [folder] in the middle of a run, before the first [op] in [root]. */
    private fun pickDuring(op: String, root: String, folder: String) {
        reachable += folder
        storage.beforeOp = { now, at, _, _ ->
            if (now == op && at.startsWith(root)) {
                storage.beforeOp = { _, _, _, _ -> }
                pick(folder)
            }
        }
    }

    @Test
    fun `another folder picked while they are copied is where they go`() {
        pickDuring("createDirectory", "/card", "/usb")
        pick("/card")
        run()
        move shouldBe DownloadsMove.COPYING
        run()
        move shouldBe DownloadsMove.NONE
        at("/usb") shouldBe listOf("one")
        at("/card") shouldBe emptyList()
    }

    @Test
    fun `the same folder picked again while it is being given up keeps the downloads`() {
        halfway()
        pickDuring("rename", "/card", "/card")
        ownDownloads.cancel()
        run()
        move shouldBe DownloadsMove.COPYING
        run()
        move shouldBe DownloadsMove.NONE
        at("/card") shouldBe listOf("one", "two")
        at("/app") shouldBe emptyList()
    }

    @Test
    fun `another folder picked while the app's own go leaves what is in the first one`() {
        clearing()
        pickDuring("rename", "/app", "/usb")
        run()
        move shouldBe DownloadsMove.COPYING
        run()
        move shouldBe DownloadsMove.NONE
        preferences.baseStorageDirectory.get() shouldBe "/usb"
        at("/card") shouldBe listOf("one")
    }

    /** One of two chapters is only in /card by now, the other also in the app. */
    private fun halfCleared() {
        storage.putFolder("/app/downloads/Src/Two", "Ch 2", mapOf("002.jpg" to "two".toByteArray()))
        storage.deleteFails = { it == "002.jpg" }
        pick("/card")
        run()
        storage.deleteFails = { false }
        move shouldBe DownloadsMove.CLEARING
        storage.names("/app/downloads") shouldBe listOf("Src")
        storage.names("/app/downloads/Src") shouldBe listOf("Two")
    }

    @Test
    fun `half cleared, the same folder picked again keeps all there is`() {
        halfCleared()
        pick("/card")
        restart()
        run()
        move shouldBe DownloadsMove.NONE
        at("/card") shouldBe listOf("one", "two")
        at("/app") shouldBe emptyList()
    }

    @Test
    fun `half cleared, another folder called off leaves the first one's`() {
        halfCleared()
        reachable += "/usb"
        pick("/usb")
        ownDownloads.cancel()
        run()
        move shouldBe DownloadsMove.NONE
        preferences.hasFolder shouldBe false
        at("/card") shouldBe listOf("one", "two")
        at("/usb") shouldBe emptyList()
    }

    @Test
    fun `without room for one from just before the switch, it stays in the app until there is`() {
        clearing()
        storage.putFolder("/app/downloads/Src/One", "Ch 8", mapOf("001.jpg" to "late".toByteArray()))
        storage.syncFails = { true }
        run()
        move shouldBe DownloadsMove.CLEARING
        ("late" in at("/app")) shouldBe true
        restart()
        storage.syncFails = { false }
        run()
        move shouldBe DownloadsMove.NONE
        at("/card") shouldBe listOf("one", "late")
    }

    /**
     * Whatever happens in whatever order: the app ended at any step, a folder gone and back, picked, picked again, called
     * off, without room. No chapter is ever lost or half there, what a folder had stays, and the move always ends.
     */
    @Test
    fun `every event in every state`() {
        repeat(400) { seed ->
            storage.root.children.clear()
            storage.failList.clear()
            storage.syncFails = { false }
            File(dir, "neiro_downloads_move").delete()
            preferences.downloadsMove.delete()
            preferences.baseStorageDirectory.delete()
            reachable += setOf("/card", "/usb")
            val chapters = mapOf(
                "Src/One/Ch 1" to mapOf("001.jpg" to "a1", "002.jpg" to "a2"),
                "Src/One/Ch 2" to mapOf("001.jpg" to "b1", "002.jpg" to "b2"),
                "Src/Two/Ch 1" to mapOf("001.jpg" to "c1", "002.jpg" to "c2"),
            )
            fun put(root: String, path: String) = storage.putFolder(
                "$root/downloads/${path.substringBeforeLast('/')}",
                path.substringAfterLast('/'),
                chapters.getValue(path).mapValues { it.value.toByteArray() },
            )
            chapters.keys.forEach { put("/app", it) }
            // The same chapter, but the user's
            put("/usb", "Src/One/Ch 2")
            val _ = storage.mkdirs("/card/downloads")
            restart()

            fun at(root: String, path: String) = storage.dir("$root/downloads/$path")?.children
                ?.mapValues { (it.value as FakeStorage.Entry.File).data.decodeToString() }

            val random = Random(seed)
            val done = ArrayList<String>()
            fun check() = withClue("$seed: $done, ${move.name} ${preferences.baseStorageDirectory.get()}") {
                chapters.forEach { (path, whole) ->
                    val found = listOf("/app", "/card", "/usb").mapNotNull { at(it, path) }
                    found.toSet() shouldBe setOf(whole)
                }
                at("/usb", "Src/One/Ch 2") shouldBe chapters.getValue("Src/One/Ch 2")
                if (move == DownloadsMove.NONE && preferences.hasFolder) at("/app") shouldBe emptyList()
            }

            fun live(crashAfter: Int = Int.MAX_VALUE) {
                storage.crashAt = if (crashAfter == Int.MAX_VALUE) crashAfter else storage.ops + crashAfter
                try {
                    run()
                } catch (_: Crash) {
                    storage.powerCut()
                    restart()
                }
                storage.crashAt = Int.MAX_VALUE
            }
            repeat(14) {
                val folder = listOf("/card", "/usb").random(random)
                when (val event = random.nextInt(8)) {
                    0, 1 -> if (folder in reachable) pick(folder).also { done += "pick $folder" }
                    2 -> ownDownloads.cancel().also { done += "cancel" }
                    3 -> gone(folder).also { done += "gone $folder" }
                    4 -> {
                        reachable += folder
                        storage.failList -= "$folder/downloads"
                        done += "back $folder"
                    }
                    5 -> {
                        val isFull = random.nextBoolean()
                        storage.syncFails = { isFull }
                        done += if (isFull) "full" else "room"
                    }
                    else -> {
                        val steps = if (event == 6) random.nextInt(25) else Int.MAX_VALUE
                        done += "run $steps"
                        live(steps)
                    }
                }
                check()
            }
            reachable += setOf("/card", "/usb")
            storage.failList.clear()
            storage.syncFails = { false }
            live()
            done += "end"
            check()
            withClue("$seed: $done") {
                move shouldBe DownloadsMove.NONE
                ownDownloads.state.value shouldBe null
            }
        }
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
