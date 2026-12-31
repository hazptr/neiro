package neiro.pictures

import android.graphics.Bitmap
import android.graphics.Insets
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.PixelCopy
import android.view.View
import android.view.WindowInsets
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.navigation3.runtime.result.LocalResultEventBus
import androidx.navigation3.runtime.result.rememberResultEventBus
import androidx.work.Configuration
import androidx.work.WorkManager
import coil3.SingletonImageLoader
import eu.kanade.domain.ui.model.AppTheme
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.util.view.setComposeContent
import mihon.app.di.appGraph
import mihon.core.navigation.HomeRoute
import mihon.core.navigation.LocalNavigator
import mihon.core.navigation.rememberNavigator
import neiro.look.Look
import neiro.look.LookPreferences
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowEnvironment
import org.robolectric.shadows.ShadowLog
import java.io.File
import java.time.Duration
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.ThreadPoolExecutor.CallerRunsPolicy
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/** One picture of a screen. */
data class Shot(val look: Look, val isDark: Boolean, val size: Size, val font: Float, val isRtl: Boolean) {

    /** With [bar] at the screen's foot. [isPage]: only for the [pages] that are made to fit, in fewer kinds. */
    enum class Size(
        val width: Int,
        val height: Int,
        val bar: Int = 24,
        val isPage: Boolean = false,
        val dpi: Int = 320,
    ) {
        SMALL(360, 640),
        PHONE(411, 914),
        TABLET(800, 1280),
        WIDE(1280, 800),
        PHONE3(411, 914, bar = 48, isPage = true),
        MIDDLE(393, 852, isPage = true),
        MIDDLE3(393, 852, bar = 48, isPage = true),
        SHORT(360, 800, isPage = true),
        SHORT3(360, 800, bar = 48, isPage = true),

        /** A phone on its side, only for those in [turned]. */
        TURNED(914, 411),

        /** 1080 pixels at 450 dpi, where two fields beside each other don't come out even; only for those in [uneven]. */
        UNEVEN(384, 811, dpi = 450),
    }

    val name = listOf(size, if (isRtl) "rtl" else "ltr", look, if (isDark) "dark" else "light", font)
        .joinToString("-").lowercase()

    /** Right to left in Arabic, as that is where it is seen; of Egypt, which has digits of its own. */
    val qualifiers = listOf(
        if (isRtl) "ar-rEG-ldrtl" else "en-ldltr",
        "sw${minOf(size.width, size.height)}dp-w${size.width}dp-h${size.height}dp",
        if (size.width > size.height) "land" else "port",
        if (isDark) "night" else "notnight",
        "${size.dpi}dpi",
    ).joinToString("-")

    /** Whether [screen] is drawn so. */
    fun isOf(screen: String): Boolean = when {
        size == Size.TURNED -> screen in turned
        size == Size.UNEVEN -> screen in uneven
        size.isPage -> screen in pages && !isDark && font < 2f
        else -> true
    }

    companion object {
        val all = buildList {
            for (size in Size.entries) {
                for (isRtl in listOf(false, true)) {
                    for (font in listOf(1f, 1.3f, 2f)) {
                        for (look in Look.entries) {
                            for (isDark in listOf(
                                false,
                                true,
                            )) {
                                add(Shot(look, isDark, size, font, isRtl))
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Draws the app's own composables, in the app itself as Robolectric runs it, to pictures: each of [screens] as every
 * [Shot]. [Run] starts it. In the pictures' folder `findings-*.tsv` list what [findings] say of them.
 *
 * One test for all: the app holds its objects for the process, so there is one app.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [37])
class Pictures {

    private val app = RuntimeEnvironment.getApplication()
    private val main = shadowOf(Looper.getMainLooper())

    /** Writing a large picture takes as long as drawing it. */
    private val writers = ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS, ArrayBlockingQueue(4), CallerRunsPolicy())
    private val out = File(System.getProperty("neiro.pictures")!!)

    @Test
    fun draw() {
        SystemClock.setCurrentTimeMillis(Shelf.now.toEpochMilliseconds())
        // Frames come as the clock is moved on. Else they go on until nothing moves, which a long name in the reader does
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(FRAME)
        // Animations end at once
        Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        app.appGraph.uiPreferences.appTheme.set(AppTheme.DEFAULT)
        ShadowEnvironment.addExternalDir("shared")
        WorkManager.initialize(app, Configuration.Builder().build())
        SingletonImageLoader.setUnsafe(Drawn.loader(app))
        Shelf.fill(app)

        val only = Regex(System.getProperty("neiro.pictures.shots").orEmpty())
        val asked = System.getProperty("neiro.pictures.screens").orEmpty().split(',').filter { it.isNotEmpty() }
        val unknown = asked - screens.keys
        require(unknown.isEmpty()) { "No screen $unknown, there are ${screens.keys.joinToString()}" }
        // Every so many-th of them, for a few of these beside each other
        val (part, parts) = (System.getProperty("neiro.pictures.part") ?: "0/1").split('/').map { it.toInt() }
        val shots = Shot.all.filter { only.containsMatchIn(it.name) }.filterIndexed { at, _ -> at % parts == part }
        File(out, "findings-$part.tsv").apply { parentFile!!.mkdirs() }.printWriter().use { found ->
            screens.filterKeys { asked.isEmpty() || it in asked }.forEach { (name, screen) ->
                shots.filter { it.isOf(name) }.forEach { shot ->
                    val file = File(out, "$name/${shot.name}.png").apply { parentFile!!.mkdirs() }
                    draw(shot, screen, file).forEach { found.println("$name\t${shot.name}\t$it") }
                }
                ShadowLog.getLogs().filter { it.type >= Log.ERROR && it.tag !in EXPECTED && CANCELLED !in it.msg }
                    .map { "${it.tag}: ${it.msg.lines().first()}" }.distinct()
                    .forEach { println("$name logged $it") }
                ShadowLog.clear()
            }
        }
        writers.shutdown()
        check(writers.awaitTermination(1, TimeUnit.MINUTES))
    }

    private fun draw(shot: Shot, screen: Screen, file: File): List<String> {
        LookPreferences.instance.pick(shot.look)
        RuntimeEnvironment.setQualifiers(shot.qualifiers)
        RuntimeEnvironment.setFontScale(shot.font)
        val controller = Robolectric.buildActivity(ComponentActivity::class.java)
        val activity = controller.get()
        activity.setTheme(R.style.Theme_Tachiyomi)
        controller.setup()
        activity.findViewById<View>(android.R.id.content).setOnApplyWindowInsetsListener { _, _ ->
            bars(activity, shot.size.bar)
        }
        activity.setComposeContent {
            val navigator = rememberNavigator(HomeRoute)
            CompositionLocalProvider(
                LocalNavigator provides navigator,
                LocalResultEventBus provides rememberResultEventBus(),
                content = screen,
            )
        }
        val picture = settled(activity)
        val found = findings(activity.window.decorView, shot.size.isPage)
        writers.execute {
            file.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
            picture.recycle()
        }
        controller.pause().stop().destroy()
        main.idle()
        return found
    }

    /** The window once it no longer changes: what is read on other threads comes in between. */
    private fun settled(activity: ComponentActivity): Bitmap {
        val view = activity.window.decorView
        var last: Bitmap? = null
        repeat(40) {
            repeat(2) { main.idleFor(FRAME) }
            awaitQuiet()
            repeat(2) { main.idleFor(FRAME) }
            val now = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            PixelCopy.request(activity.window, now, { check(it == PixelCopy.SUCCESS) }, Handler(Looper.getMainLooper()))
            main.idle()
            if (last?.sameAs(now) == true) return now
            last?.recycle()
            last = now
        }
        println("Still moving: ${view.width}x${view.height}")
        return last!!
    }

    /** Until the other threads had nothing to do for a moment: one coroutine often starts the next. */
    private fun awaitQuiet() {
        var quiet = 0
        repeat(100) {
            quiet = if (isWorking()) 0 else quiet + 1
            if (quiet == 3) return
            Thread.sleep(1)
        }
    }

    /** Whether a coroutine runs on another thread. */
    private fun isWorking(): Boolean {
        val threads = arrayOfNulls<Thread>(Thread.activeCount() * 2)
        val count = Thread.enumerate(threads)
        return threads.take(count).any {
            it!!.name.startsWith("DefaultDispatcher") && it.state in WORKING
        }
    }

    /** Room for the clock and the navigation [bar], which aren't drawn. */
    private fun bars(activity: ComponentActivity, bar: Int): WindowInsets {
        fun px(dp: Int) = (dp * activity.resources.displayMetrics.density).roundToInt()
        return WindowInsets.Builder()
            .setInsets(WindowInsets.Type.statusBars(), Insets.of(0, px(28), 0, 0))
            .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, px(bar)))
            .build()
    }

    companion object {
        private val FRAME = Duration.ofMillis(16)

        private val WORKING = setOf(Thread.State.RUNNABLE, Thread.State.BLOCKED)

        /** Mihon's migrations, which run before there is a WorkManager. */
        private val EXPECTED = setOf("DeferredCoroutine")

        /** What was still read for a screen as it closed. */
        private const val CANCELLED = "JobCancellationException"

        @JvmStatic
        @BeforeClass
        fun handler() {
            // The app's own hands on to it
            Thread.setDefaultUncaughtExceptionHandler { _, e -> e.printStackTrace() }
        }
    }
}
