package neiro.app

import android.content.Context
import eu.kanade.presentation.util.formattedMessage
import eu.kanade.tachiyomi.network.HttpException
import eu.kanade.tachiyomi.util.system.isOnline
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR
import java.io.FileNotFoundException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class OfflineErrorsTest {

    private val context = mockk<Context>()
    private val unresolved = "Unable to resolve host \"example.org\": No address associated with hostname"

    @BeforeEach
    fun mock() {
        mockkStatic("eu.kanade.tachiyomi.util.system.NetworkExtensionsKt")
        mockkStatic("tachiyomi.core.common.i18n.LocalizeKt")
        every { context.stringResource(MR.strings.exception_offline) } returns OFFLINE
        every { context.isOnline() } returns false
    }

    @AfterEach
    fun unmock() = unmockkAll()

    @Test
    fun `offline a failed request says so, however it was passed on`() {
        listOf(
            IOException(unresolved),
            UnknownHostException(unresolved),
            ConnectException("Failed to connect"),
            SocketTimeoutException("timeout"),
            RuntimeException("Search failed", UnknownHostException(unresolved)),
        ).forEach {
            OfflineErrors.message(context, it) shouldBe OFFLINE
            with(context) { it.formattedMessage } shouldBe OFFLINE
        }
    }

    @Test
    fun `online it keeps its text`() {
        every { context.isOnline() } returns true
        OfflineErrors.message(context, IOException("Session expired")) shouldBe "Session expired"
        with(context) { IOException("Session expired").formattedMessage } shouldBe "Session expired"
    }

    @Test
    fun `offline other errors keep their text`() {
        listOf(
            IllegalStateException("Log in first"),
            HttpException(404),
            FileNotFoundException("page 3 is gone"),
            Exception("No pages found"),
        ).forEach { OfflineErrors.message(context, it) shouldBe it.message }
    }

    private companion object {
        const val OFFLINE = "No Internet connection"
    }
}
