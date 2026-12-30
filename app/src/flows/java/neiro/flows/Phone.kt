package neiro.flows

import android.app.Application
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.test.runner.lifecycle.ApplicationLifecycleCallback
import androidx.test.runner.lifecycle.ApplicationLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.ApplicationStage
import androidx.work.Configuration
import androidx.work.WorkManager
import eu.kanade.tachiyomi.BuildConfig
import eu.kanade.tachiyomi.ui.main.MainActivity
import mihon.app.di.AppGraph
import mihon.app.di.appGraph
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowLog
import java.io.File
import kotlin.time.Duration

/** The app with its own start, graph, database and workers, and its screens from the first look at them on. */
internal class Phone(folder: File, val sites: Sites) {
    val clock = AppClock { sites.calls }
    val start: Duration = clock.now
    val home = Home(File(folder, "phone"))
    private val app: Application
    private val finger by lazy { open() }
    val graph: AppGraph get() = app.appGraph

    /** Kept here, as the registry holds it only weakly. */
    private val beforeStart = ApplicationLifecycleCallback { app, stage ->
        if (stage == ApplicationStage.PRE_ON_CREATE) prepare(app)
    }

    init {
        // Frames come as the clock goes on
        ShadowChoreographer.setPaused(true)
        ApplicationLifecycleMonitorRegistry.getInstance().addLifecycleCallback(beforeStart)
        app = RuntimeEnvironment.getApplication()
        clock.settle()
    }

    private fun open(): Finger {
        val _ = Robolectric.buildActivity(MainActivity::class.java).setup()
        clock.settle()
        return Finger(clock)
    }

    private fun prepare(app: Application) {
        val work = Configuration.Builder().setExecutor(clock.workers).setTaskExecutor(clock.workers)
            .setClock { SystemClock.uptimeMillis() }.setDefaultProcessName(Application.getProcessName())
        WorkManager.initialize(app, work.build())
        // Animations end at once, as a user may set it
        if (!Flow.IS_ANIMATED) {
            Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        }
        shadowOf(app.packageManager).setInstallSourceInfo(app.packageName, null, null)
        ShelfSource.install(app)
        sites.answerFor(app.appGraph.networkHelper)
    }

    fun tap(words: String) = finger.tap(words)
    fun see(words: String) = finger.see(words)
    fun seeNo(words: String) = finger.seeNo(words)
    fun back() = finger.back()

    /** Waits until [isSo]. */
    fun until(what: String, isSo: () -> Boolean) = clock.until(what = { "$what\n$this" }, isSo = isSo)

    override fun toString() = "The screen says:\n${finger.screen()}\n\nAsked:\n${sites.asked.joinToString("\n")}" +
        "\n\nSent:\n${sites.sent.joinToString("\n")}\n\nLogged:\n${logged()}"

    /** Warnings, each with what caused it but without the calls. */
    private fun logged() = ShadowLog.getLogs().filter { it.type >= Log.WARN && it.tag !in NOISE }
        .flatMap { log -> log.msg.lines().filterNot { it.startsWith("\tat") }.map { "${log.tag}: $it" } }
        .joinToString("\n")

    companion object {
        /** The app's folder on the phone, as Robolectric calls it. */
        const val FOLDER = "${BuildConfig.APPLICATION_ID}-dataDir"

        private val NOISE = setOf("OverlayConfig", "PackageInfo", "RealImageLoader", "WindowOnBackDispatcher")

        /** The app's time starts at the real one, or after what the part before it came to. */
        fun setClock(folder: File) {
            val before = File(folder, "clock").takeIf { it.exists() }?.readText()?.toLong() ?: 0
            SystemClock.setCurrentTimeMillis(maxOf(System.currentTimeMillis(), before + 1_000))
        }
    }
}
