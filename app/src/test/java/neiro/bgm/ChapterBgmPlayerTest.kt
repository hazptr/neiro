package neiro.bgm

import android.content.Context
import android.media.AudioManager
import android.net.Uri
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class ChapterBgmPlayerTest {

    private val audio = mockk<AudioManager>(relaxed = true)
    private val context = mockk<Context> { every { getSystemService(AudioManager::class.java) } returns audio }
    private val cache = mockk<BgmCache>()

    private fun TestScope.player() = ChapterBgmPlayer(backgroundScope, context, cache, onSilenced = {})

    @Test
    fun `coming back to a reader without music leaves other apps' sound alone`() = runTest {
        val player = player()
        player.pause()
        player.resume()
        verify(exactly = 0) { audio.requestAudioFocus(any()) }
    }

    @Test
    fun `a downloaded track that just failed isn't opened again`() = runTest {
        mockkStatic(Uri::class)
        try {
            every { Uri.parse(any()) } returns mockk(relaxed = true)
            every { cache.recentlyFailed("file:///track") } returns true
            player().load(BgmTrack.downloaded("file:///track"), source = null) shouldBe null
        } finally {
            unmockkStatic(Uri::class)
        }
    }
}
