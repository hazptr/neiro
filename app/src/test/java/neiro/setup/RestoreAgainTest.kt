package neiro.setup

import android.content.Context
import android.net.Uri
import androidx.work.WorkManager
import eu.kanade.tachiyomi.data.backup.restore.BackupRestoreWorker
import eu.kanade.tachiyomi.data.backup.restore.RestoreOptions
import eu.kanade.tachiyomi.util.system.workManager
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.verify
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import neiro.series.FakeSharedPreferences
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.core.common.preference.Preference
import java.io.IOException
import java.time.LocalDateTime
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** Restore again after one that stopped before its worker had anything to do. */
class RestoreAgainTest {

    private val store = AndroidPreferenceStore(FakeSharedPreferences())
    private val stage = store.getString(Preference.appStateKey("neiro_restore_stage"), "NONE")
    private val uris = ConcurrentHashMap<String, Uri>()
    private val work = mockk<WorkManager> { every { getWorkInfosByTagFlow(any()) } returns flowOf(emptyList()) }
    private val context = mockk<Context>()
    private val files = mockk<RestoreFiles>(relaxed = true) { every { lasting(any()) } answers { firstArg() } }
    private lateinit var restore: Restore

    @BeforeEach
    fun setUp() {
        mockkStatic(Uri::class)
        every { Uri.parse(any()) } answers { uri(firstArg()) }
        mockkStatic("eu.kanade.tachiyomi.util.system.WorkManagerExtensionsKt")
        every { context.workManager } returns work
        mockkObject(BackupRestoreWorker.Companion)
        every { BackupRestoreWorker.start(any(), any(), any(), any()) } returns Unit
        every { BackupRestoreWorker.stop(any()) } returns Unit
        restart()
    }

    private fun restart() {
        restore = Restore(context, mockk(), files, mockk(relaxed = true), mockk(relaxed = true), mockk(), store)
    }

    @AfterEach
    fun tearDown() {
        restore.cancel()
    }

    private fun uri(name: String) = uris.computeIfAbsent(name) {
        mockk {
            every { authority } returns "app"
            every { this@mockk.toString() } returns name
        }
    }

    private fun awaitStopped() = runBlocking {
        withTimeout(5.seconds) { while (stage.get() != "STOPPED") delay(5.milliseconds) }
    }

    /** Its worker begins, and nothing of it or of the [others] is left to run. */
    private fun begin(vararg others: Job) = runBlocking {
        restore.onBegin()
        (others.toList() + restore.startJob!!).forEach { it.join() }
    }

    private val some = RestoreOptions(appSettings = false, sourceSettings = false)

    @Test
    fun `the first one that couldn't be copied is tried again, also by the app started again`() {
        every { files.nameOf(uri("shared")) } returns "app_2026-12-30_22-24.tachibk"
        every { files.lasting(any()) } throws IOException("No space left")
        restore.start(uri("shared"), some)
        awaitStopped()
        restart()
        every { files.lasting(any()) } answers { uri("copy") }
        restore.again()
        verify(timeout = 5_000) { BackupRestoreWorker.start(work, uri("copy"), some, any()) }
        begin()
        verify(exactly = 1) { BackupRestoreWorker.start(any(), any(), any(), any()) }
        verify(exactly = 2) { files.lasting(uri("shared")) }
        // Its copy has no date in its name
        runBlocking { restore.made.first() } shouldBe LocalDateTime.of(2026, 12, 30, 22, 24)
    }

    @Test
    fun `one called off while it was copied is tried again, not the one before it`() {
        restore.start(uri("before"), RestoreOptions())
        verify(timeout = 5_000) { BackupRestoreWorker.start(work, uri("before"), RestoreOptions(), any()) }
        restore.cancel()
        val isCopying = CountDownLatch(1)
        val isCopied = CountDownLatch(1)
        every { files.lasting(any()) } answers {
            isCopying.countDown()
            isCopied.await(5, TimeUnit.SECONDS) shouldBe true
            firstArg()
        }
        restore.start(uri("slow"), some)
        isCopying.await(5, TimeUnit.SECONDS) shouldBe true
        val calledOff = restore.startJob!!
        restore.cancel()
        restore.again()
        isCopied.countDown()
        verify(timeout = 5_000) { BackupRestoreWorker.start(work, uri("slow"), some, any()) }
        begin(calledOff)
        verify(exactly = 1) { BackupRestoreWorker.start(work, uri("slow"), any(), any()) }
        verify(exactly = 1) { BackupRestoreWorker.start(work, uri("before"), any(), any()) }
    }

    @Test
    fun `seen, its file is let go of and forgotten`() {
        restore.start(uri("shared"), some)
        verify(timeout = 5_000) { BackupRestoreWorker.start(work, uri("shared"), some, any()) }
        restore.cancel()
        restore.seen()
        verify(timeout = 5_000) { files.clear(uri("shared")) }
        store.getString(Preference.appStateKey("neiro_restore_file"), "").isSet() shouldBe false
        store.getString(Preference.appStateKey("neiro_restore_parts"), "").isSet() shouldBe false
        // Its worker had begun just then: there is nothing to restore again
        restore.onBegin()
        restore.isOpen shouldBe false
        restore.onStopped(null)
        restore.isOpen shouldBe false
    }
}
