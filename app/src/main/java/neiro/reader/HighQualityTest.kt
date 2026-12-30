package neiro.reader

import android.os.Process
import androidx.webgpu.BackendType
import ca.mpreg.webgpuviewer.renderer.WebGpuOptions
import ca.mpreg.webgpuviewer.renderer.WebGpuRenderer
import eu.kanade.tachiyomi.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.seconds

/**
 * Makes the high quality reader fail, in debug and benchmark builds only: `adb shell setprop debug.neiro.hq <way>`, then
 * start the app again. `init` fails before there is a device, `null` with one that draws nothing, `crash` ends the app
 * during the check, `frame` when the first page is drawn (not with the reader picked by hand), `lost` loses the device 8 seconds after a reader opens.
 */
internal object HighQualityTest {

    private fun way(): String {
        if (!BuildConfig.READER_TESTS) return ""
        return ProcessBuilder("getprop", "debug.neiro.hq").start().inputStream.bufferedReader().use {
            it.readText().trim()
        }
    }

    fun beforeStart(isCheck: Boolean = false) {
        if (!BuildConfig.READER_TESTS) return
        when (way()) {
            // Not on Android
            "init" -> WebGpuOptions.backendType = BackendType.D3D12

            "null" -> WebGpuOptions.backendType = BackendType.Null

            "crash" -> if (isCheck) Process.killProcess(Process.myPid())
        }
    }

    fun onFirstPage() {
        if (BuildConfig.READER_TESTS && way() == "frame") Process.killProcess(Process.myPid())
    }

    fun afterStart() {
        if (!BuildConfig.READER_TESTS || way() != "lost") return
        CoroutineScope(WebGpuRenderer.dispatcher).launch {
            delay(8.seconds)
            if (WebGpuRenderer.isAvailable) WebGpuRenderer.device.destroy()
        }
    }
}
