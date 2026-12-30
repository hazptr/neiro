package neiro.reader

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import ca.mpreg.webgpuviewer.renderer.WebGpuRenderer
import ca.mpreg.webgpuviewer.viewer.ImageViewerState
import eu.kanade.tachiyomi.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import logcat.LogPriority
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.util.system.logcat
import java.io.File
import java.io.IOException

/**
 * Whether the reader is the high quality one: what the user picked, else whether this device can run it. That is never
 * stored here, so an untouched setting stays out of backups.
 */
class HighQualityPreference internal constructor(
    private val picked: Preference<Boolean>,
    private val check: HighQualityCheck,
) : Preference<Boolean> by picked {

    constructor(context: Context, preferenceStore: PreferenceStore) : this(
        preferenceStore.getBoolean("pref_high_quality_renderer_key", false),
        HighQualityCheck(
            file = File(context.noBackupFilesDir, "neiro_high_quality"),
            version = "${Build.FINGERPRINT} ${BuildConfig.WEBGPU_VIEWER}",
            gpu = DeviceGpu(context),
        ),
    )

    /** Watches [state] draw its first page, in a reader or for a cover; null when the user picked the reader. */
    internal fun trial(lifecycle: Lifecycle, state: ImageViewerState, isReader: Boolean): HighQualityTrial? =
        if (picked.isSet()) null else HighQualityTrial(check, lifecycle, state, isReader)

    override fun defaultValue(): Boolean = check.canRun()

    override fun get(): Boolean = if (picked.isSet()) picked.get() else check.canRun()

    override fun changes(): Flow<Boolean> = picked.changes().map { get() }

    override fun stateIn(scope: CoroutineScope): StateFlow<Boolean> =
        changes().stateIn(scope, SharingStarted.Eagerly, get())
}

/**
 * Tries the [gpu] once for each [version] of the system and the renderer, and keeps the answer in [file]. The file says
 * so before the try, and again while a reader hasn't drawn its first page: a driver that takes the app down with it
 * isn't tried again.
 */
internal class HighQualityCheck(private val file: File, private val version: String, private val gpu: Gpu) {

    interface Gpu {
        /** Asked first, without touching the driver. */
        fun hasVulkan(): Boolean

        /** Starts it; whether it draws, and isn't the processor in disguise. */
        fun start(): Boolean
    }

    private enum class State { CHECKING, STARTS, DRAWING, DRAWS, OFF }

    private var state: State? = null

    /** Who is drawing the first page: a reader opens before the last one is gone. */
    private var drawer: Any? = null

    @Synchronized
    fun canRun(): Boolean = (state ?: find().also { state = it }) != State.OFF

    /** [by] is on screen and about to draw. Until [drew] or [stop], the app going down turns the reader off. */
    @Synchronized
    fun draw(by: Any) {
        if (!canRun() || state == State.DRAWS) return
        drawer = by
        if (state == State.STARTS) keep(State.DRAWING)
    }

    /** [by] has drawn a page, which settles it. False when it wasn't on screen. */
    @Synchronized
    fun drew(by: Any): Boolean {
        if (drawer !== by) return false
        drawer = null
        keep(State.DRAWS)
        return true
    }

    /** [by] is closed or in the background, where the system may end the app. */
    @Synchronized
    fun stop(by: Any) {
        if (drawer !== by) return
        drawer = null
        keep(State.STARTS)
    }

    private fun find(): State {
        val kept = try {
            file.takeIf(File::exists)?.readLines()?.takeIf { it.size == 2 && it[0] == version }?.get(1)
        } catch (_: IOException) {
            null
        }
        when (State.entries.find { it.name == kept }) {
            State.STARTS -> return State.STARTS

            State.DRAWS -> return State.DRAWS

            State.OFF -> return State.OFF

            // The app went down in the middle of it
            State.CHECKING, State.DRAWING -> {
                keep(State.OFF)
                return State.OFF
            }

            null -> {}
        }
        // Not without the note
        val works = gpu.hasVulkan() && keep(State.CHECKING) && gpu.start()
        logcat(LogPriority.INFO) { "High quality reader by default: $works" }
        val found = if (works) State.STARTS else State.OFF
        keep(found)
        return found
    }

    @IgnorableReturnValue
    private fun keep(state: State): Boolean {
        this.state = state
        return try {
            file.writeText("$version\n$state")
            true
        } catch (e: IOException) {
            logcat(LogPriority.WARN, e) { "High quality reader's check not kept" }
            false
        }
    }
}

/** Tells the [check] whether one viewer gets its first page drawn. Main thread, but for the page. */
internal class HighQualityTrial(
    private val check: HighQualityCheck,
    private val lifecycle: Lifecycle,
    private val state: ImageViewerState,
    /** A cover drawn says nothing about a reader. */
    private val isReader: Boolean,
) : DefaultLifecycleObserver {

    @Volatile
    private var isDone = false

    init {
        state.onPagePresented = ::onPagePresented
        lifecycle.addObserver(this)
    }

    override fun onResume(owner: LifecycleOwner) {
        if (!isDone) check.draw(this)
    }

    override fun onPause(owner: LifecycleOwner) = check.stop(this)

    private fun onPagePresented() {
        HighQualityTest.onFirstPage()
        if (isReader) {
            // Drawn in the background: the next one counts
            if (!check.drew(this)) return
        } else {
            check.stop(this)
        }
        isDone = true
        state.onPagePresented = null
    }

    fun close() {
        state.onPagePresented = null
        lifecycle.removeObserver(this)
        check.stop(this)
    }
}

private class DeviceGpu(private val context: Context) : HighQualityCheck.Gpu {

    override fun hasVulkan(): Boolean =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_VERSION, VULKAN_1_1)

    override fun start(): Boolean {
        HighQualityTest.beforeStart(isCheck = true)
        return WebGpuRenderer.isAvailable && !WebGpuRenderer.isSoftware
    }
}

private const val VULKAN_1_1 = 0x401000
