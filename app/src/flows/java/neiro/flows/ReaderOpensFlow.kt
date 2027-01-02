package neiro.flows

import android.app.Application
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import eu.kanade.tachiyomi.ui.reader.viewer.Viewer
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.isActive
import neiro.reader.rememberViewerScope
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import java.time.Duration

/**
 * The viewer and its loading sign come into the reader's page in the very frame in which a message comes over it. Not
 * the whole app: there it is chance when they do.
 */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [37], application = Application::class)
class ReaderOpensFlow {
    private var viewer by mutableStateOf<Viewer?>(null)
    private var hasMessage by mutableStateOf(false)
    private val scopes = LinkedHashSet<CoroutineScope>()
    private var isDrawn = false

    @Composable
    private fun Message() {
        if (hasMessage) Box {}
    }

    @Test
    fun `a message comes with the viewer`() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
            val scope = rememberViewerScope(viewer)
            Box {
                if (viewer != null) {
                    Box {}
                    Box {}
                }
            }
            Message()
            SideEffect {
                scopes += scope
                isDrawn = hasMessage
            }
        }
        val main = shadowOf(Looper.getMainLooper())
        main.idleFor(Duration.ofSeconds(1))
        viewer = mockk()
        hasMessage = true
        main.idleFor(Duration.ofSeconds(1))
        assertEquals("Drawn", true, isDrawn)
        assertEquals("Ends with its viewer", listOf(false, true), scopes.map { it.isActive })
    }
}
