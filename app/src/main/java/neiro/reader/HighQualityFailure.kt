package neiro.reader

import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import ca.mpreg.webgpuviewer.renderer.WebGpuRenderer
import ca.mpreg.webgpuviewer.viewer.ImageViewerState
import eu.kanade.tachiyomi.ui.main.MainActivity
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.model.ViewerChapters
import eu.kanade.tachiyomi.ui.reader.viewer.ReaderThemedContent
import eu.kanade.tachiyomi.ui.reader.viewer.Viewer
import eu.kanade.tachiyomi.util.system.createReaderThemeContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import logcat.LogPriority
import mihon.app.di.appGraph
import tachiyomi.core.common.util.system.logcat
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/** Why the high quality reader draws nothing, which holds until the app starts again. The reader says so. */
object HighQualityFailure {

    enum class Kind { CANNOT_RUN, STOPPED }

    private val kind = MutableStateFlow<Kind?>(null)

    /** The viewer with the message. Main thread only. */
    internal var shown: Viewer? = null

    /** Whether the reader shows the message, so nobody is reading. */
    val isShown: Boolean get() = shown != null

    /** Null while it works. Starts the renderer. */
    fun find(): Kind? {
        if (kind.value != null) return kind.value
        HighQualityTest.beforeStart()
        if (WebGpuRenderer.isAvailable) {
            WebGpuRenderer.onDeviceLost = { report(WebGpuRenderer.unavailableReason) }
            HighQualityTest.afterStart()
        }
        // Also when the device went before anyone listened
        if (!WebGpuRenderer.isAvailable) {
            val isLost = WebGpuRenderer.initError == null
            fail(if (isLost) Kind.STOPPED else Kind.CANNOT_RUN, WebGpuRenderer.unavailableReason)
        }
        return kind.value
    }

    /** From the renderer, on any thread; without a [reason] there is only nothing to draw to for now. */
    fun report(reason: String?) {
        if (reason != null) fail(Kind.STOPPED, reason)
    }

    private fun fail(failure: Kind, reason: String?) {
        if (kind.compareAndSet(null, failure)) logcat(LogPriority.ERROR) { "High quality reader: $failure, $reason" }
    }

    /** From `ReaderActivity.onCreate`: calls [onFailed] once it has failed. */
    fun watch(activity: ComponentActivity, onFailed: () -> Unit) {
        activity.lifecycleScope.launch { kind.filterNotNull().collect { onFailed() } }
    }

    /** What the reader shows instead of the high quality one; null while that works. */
    fun viewer(activity: ReaderActivity): Viewer? = find()?.let { FailedViewer(activity, it) }
}

/** Tells that the high quality reader failed. Selects no page, so nothing counts as read. */
private class FailedViewer(
    private val activity: ReaderActivity,
    private val kind: HighQualityFailure.Kind,
) : Viewer {

    /** The loading sign is in its place before. */
    private var isOpen by mutableStateOf(false)

    init {
        HighQualityFailure.shown = this
    }

    override fun destroy() {
        // The next one is made before this one goes
        if (HighQualityFailure.shown === this) HighQualityFailure.shown = null
    }

    override fun setChapters(chapters: ViewerChapters) {
        isOpen = true
        activity.onTransitionSelected()
    }

    override fun moveToPage(page: ReaderPage) {}

    override fun moveForward() {}

    override fun moveBackward() {}

    @Composable
    override fun Content(modifier: Modifier) {
        if (!isOpen) return
        val context = LocalContext.current
        ReaderThemedContent(remember(context) { context.createReaderThemeContext() }) {
            Column(
                modifier = modifier
                    .fillMaxSize()
                    .pointerInput(Unit) { detectTapGestures { activity.toggleMenu() } }
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            ) {
                val hasStopped = kind == HighQualityFailure.Kind.STOPPED
                val message = when (kind) {
                    HighQualityFailure.Kind.CANNOT_RUN -> MR.strings.neiro_high_quality_cannot_run
                    HighQualityFailure.Kind.STOPPED -> MR.strings.neiro_high_quality_stopped
                }
                Text(
                    text = stringResource(message),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    textAlign = TextAlign.Center,
                )
                if (hasStopped) {
                    Button(onClick = ::restartApp) { Text(stringResource(MR.strings.neiro_restart_app)) }
                    OutlinedButton(onClick = ::useStandard) {
                        Text(stringResource(MR.strings.neiro_use_standard_reader))
                    }
                } else {
                    Button(onClick = ::useStandard) { Text(stringResource(MR.strings.neiro_use_standard_reader)) }
                }
            }
        }
    }

    private fun useStandard() {
        activity.appGraph.basePreferences.highQualityRenderer.set(false)
        activity.remakeViewer()
        activity.viewModel.restartReadTimer()
    }

    /** Back to the page the reader is on, with the app under it. */
    private fun restartApp() {
        val app = Intent.makeRestartActivityTask(Intent(activity, MainActivity::class.java).component)
        val chapter = activity.viewModel.state.value.currentChapter
        val reader = chapter?.let {
            ReaderActivity.newIntent(activity, activity.viewModel.manga?.id, it.chapter.id)
                .putExtra("page_index", it.requestedPage)
        }
        activity.startActivities(listOfNotNull(app, reader).toTypedArray())
        Runtime.getRuntime().exit(0)
    }
}

/** For the picture of a cover in [state]: [block], or [onFailed] when the renderer can't draw it. */
@Composable
fun CoverEffect(key: Any?, state: ImageViewerState, onFailed: () -> Unit, block: suspend CoroutineScope.() -> Unit) {
    val preference = LocalContext.current.appGraph.basePreferences.highQualityRenderer
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(state, lifecycle) {
        val trial = preference.trial(lifecycle, state, isReader = false)
        onDispose { trial?.close() }
    }
    LaunchedEffect(key) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Cover not drawn by the high quality renderer" }
            onFailed()
        }
    }
}
