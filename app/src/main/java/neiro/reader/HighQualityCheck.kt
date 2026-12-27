package neiro.reader

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import ca.mpreg.webgpuviewer.renderer.WebGpuRenderer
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
class HighQualityPreference(
    private val picked: Preference<Boolean>,
    private val canRun: () -> Boolean,
) : Preference<Boolean> by picked {

    constructor(context: Context, preferenceStore: PreferenceStore) : this(
        preferenceStore.getBoolean("pref_high_quality_renderer_key", false),
        HighQualityCheck(
            file = File(context.noBackupFilesDir, "neiro_high_quality"),
            version = "${Build.FINGERPRINT} ${BuildConfig.WEBGPU_VIEWER}",
            gpu = DeviceGpu(context),
        )::canRun,
    )

    override fun defaultValue(): Boolean = canRun()

    override fun get(): Boolean = if (picked.isSet()) picked.get() else canRun()

    override fun changes(): Flow<Boolean> = picked.changes().map { get() }

    override fun stateIn(scope: CoroutineScope): StateFlow<Boolean> =
        changes().stateIn(scope, SharingStarted.Eagerly, get())
}

/**
 * Tries the [gpu] once for each [version] of the system and the renderer, and keeps the answer in [file]. The file says
 * so before the try: a driver that takes the app down with it isn't tried again.
 */
internal class HighQualityCheck(private val file: File, private val version: String, private val gpu: Gpu) {

    interface Gpu {
        /** Asked first, without touching the driver. */
        fun hasVulkan(): Boolean

        /** Starts it; whether it draws, and isn't the processor in disguise. */
        fun start(): Boolean
    }

    private var answer: Boolean? = null

    @Synchronized
    fun canRun(): Boolean = answer ?: find().also { answer = it }

    private fun find(): Boolean {
        val kept = try {
            file.takeIf(File::exists)?.readLines()?.takeIf { it.size == 2 && it[0] == version }?.get(1)
        } catch (_: IOException) {
            null
        }
        if (kept != null) return kept == YES
        // Not without the note
        val works = gpu.hasVulkan() && keep(CHECKING) && gpu.start()
        logcat(LogPriority.INFO) { "High quality reader by default: $works" }
        val _ = keep(if (works) YES else NO)
        return works
    }

    private fun keep(state: String): Boolean = try {
        file.writeText("$version\n$state")
        true
    } catch (e: IOException) {
        logcat(LogPriority.WARN, e) { "High quality reader's check not kept" }
        false
    }

    private companion object {
        const val CHECKING = "checking"
        const val YES = "yes"
        const val NO = "no"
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
