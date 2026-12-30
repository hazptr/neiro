package neiro.tray

import android.content.Context
import android.net.Network
import eu.kanade.tachiyomi.util.system.connectivityManager
import eu.kanade.tachiyomi.util.system.isOnline
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import neiro.live.LiveSeries
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class TrayDetailsTest {

    private val context = mockk<Context>()
    private var isOnline = false
    private var network = mockk<Network>()
    private var asked = 0
    private val series = mockk<LiveSeries>(relaxed = true) {
        coEvery { prepare(any()) } answers {
            asked++
            CompletableDeferred(if (isOnline) Result.success(mockk(relaxed = true)) else Result.failure(IOException()))
        }
    }

    @BeforeEach
    fun setUp() {
        mockkStatic("eu.kanade.tachiyomi.util.system.NetworkExtensionsKt")
        every { context.isOnline() } answers { isOnline }
        every { context.connectivityManager } returns mockk { every { activeNetwork } answers { network } }
    }

    @AfterEach
    fun tearDown() = unmockkStatic("eu.kanade.tachiyomi.util.system.NetworkExtensionsKt")

    @Test
    fun `it says that there was no connection, and has all once asked again`() = runTest {
        val details = TrayDetails({ series }, context, backgroundScope)
        advanceTimeBy(1_000)
        details.state shouldBe TrayDetails.State.Failed(offline = true)
        isOnline = true
        details.load()
        advanceTimeBy(1)
        details.state shouldBe TrayDetails.State.There
        asked shouldBe 2
    }

    @Test
    fun `a connection that went and came back is to blame, one that stays isn't`() = runTest {
        isOnline = true
        coEvery { series.prepare(any()) } answers {
            if (asked++ == 0) network = mockk()
            CompletableDeferred(Result.failure(IOException()))
        }
        val details = TrayDetails({ series }, context, backgroundScope)
        advanceTimeBy(1_000)
        details.state shouldBe TrayDetails.State.Failed(offline = true)
        details.load()
        advanceTimeBy(1)
        details.state shouldBe TrayDetails.State.Failed(offline = false)
    }

    @Test
    fun `a closed one asks nothing`() = runTest {
        val details = TrayDetails({ series }, context, backgroundScope)
        advanceTimeBy(1_000)
        details.stop()
        details.load()
        advanceTimeBy(1_000)
        asked shouldBe 1
    }
}
