package neiro.flows

import android.Manifest
import android.app.Application
import android.app.PendingIntent
import android.content.Intent
import android.content.res.Configuration.ORIENTATION_LANDSCAPE
import android.graphics.ImageDecoder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.PixelCopy
import androidx.compose.ui.geometry.Offset
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import androidx.core.graphics.luminance
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.test.runner.lifecycle.ApplicationLifecycleCallback
import androidx.test.runner.lifecycle.ApplicationLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.ApplicationStage
import androidx.work.Configuration
import androidx.work.WorkManager
import eu.kanade.tachiyomi.BuildConfig
import eu.kanade.tachiyomi.data.library.LibraryUpdateWorker
import eu.kanade.tachiyomi.data.notification.NotificationReceiver
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.ui.main.MainActivity
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import eu.kanade.tachiyomi.util.system.connectivityManager
import eu.kanade.tachiyomi.util.system.isRunning
import eu.kanade.tachiyomi.util.system.notificationManager
import eu.kanade.tachiyomi.util.system.workManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import mihon.app.di.AppGraph
import mihon.app.di.appGraph
import mihon.core.metro.metroGraph
import neiro.downloads.NotOnSourceGraph
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowLog
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ChapterUpdate
import tachiyomi.domain.history.model.HistoryUpdate
import tachiyomi.domain.manga.model.Manga
import java.io.File
import javax.imageio.ImageIO
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** The app with its own start, graph, database and workers, and its screens from the first look at them on. */
internal class Phone(folder: File, val sites: Sites, private val isAnimated: Boolean, hasSource: Boolean) {
    val clock = AppClock { sites.calls }
    val start: Duration = clock.now

    /** How long the phone is off after this part. */
    var isOffFor = Duration.ZERO

    /** For what a flow is to know after a restart. */
    val notes = folder
    val home = Home(File(folder, "phone"))
    private val app: Application

    /** There while the phone has no connection, also over a restart. */
    private val offline = File(folder, "offline")
    private val finger by lazy { open() }
    val graph: AppGraph get() = app.appGraph

    /** Kept here, as the registry holds it only weakly. */
    private val beforeStart = ApplicationLifecycleCallback { app, stage ->
        if (stage == ApplicationStage.PRE_ON_CREATE) prepare(app, hasSource)
    }

    init {
        // Frames come as the clock goes on
        ShadowChoreographer.setPaused(true)
        ApplicationLifecycleMonitorRegistry.getInstance().addLifecycleCallback(beforeStart)
        app = RuntimeEnvironment.getApplication()
        clock.settle()
    }

    private lateinit var window: ActivityController<MainActivity>

    private fun open(): Finger {
        window = Robolectric.buildActivity(MainActivity::class.java).setup()
        clock.settle()
        // The first look gives its window the focus
        return Finger(clock).also { it.screen() }
    }

    private fun prepare(app: Application, hasSource: Boolean) {
        val work = Configuration.Builder().setExecutor(clock.workers).setTaskExecutor(clock.workers)
            // As without an executor of its own: one's waits wouldn't be on the main thread
            .setWorkerCoroutineContext(Dispatchers.Default)
            .setClock { SystemClock.uptimeMillis() }.setDefaultProcessName(Application.getProcessName())
        WorkManager.initialize(app, work.build())
        // Animations end at once, as a user may set it
        if (!isAnimated) {
            Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        }
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(app.packageManager).setInstallSourceInfo(app.packageName, null, null)
        startAppLifecycle(app)
        // Android's own code gets ready with the first picture, and here falls over if several come at once
        val dot = File(notes, "dot").apply { writeBytes(Sites.PAGE) }
        val _ = ImageDecoder.decodeBitmap(ImageDecoder.createSource(dot))
        if (hasSource) ShelfSource.install(app)
        sites.answerFor(app.appGraph.networkHelper)
        connect(app, !offline.exists())
    }

    /** What tells whether the app is seen. On a phone androidx starts it from the manifest. */
    private fun startAppLifecycle(app: Application) {
        val _ = ProcessLifecycleOwner::class.java.declaredMethods.first { it.name.startsWith("attach") }
            .apply { isAccessible = true }.invoke(ProcessLifecycleOwner.get(), app)
    }

    fun tap(words: String) = finger.tap(words)
    fun tapEnd(words: String) = finger.tapEnd(words)
    fun act(words: String, label: String) = finger.act(words, label)
    fun see(words: String) = finger.see(words)
    fun seeNo(words: String) = finger.seeNo(words)
    fun back() = finger.back()

    /** From the library, or a tab. */
    fun openPage(title: String) {
        if (!says(title)) tap("Library")
        // Where one was opened before, what a tap on its cover shows is still there
        if (!says("$title ›")) tap(title)
        tap("$title ›")
    }

    /** Android closes the app's window for want of memory, and the user comes back to it. */
    fun comeBack() {
        val kept = Bundle()
        window.pause().stop().saveInstanceState(kept).destroy()
        clock.pass(1.seconds)
        window = Robolectric.buildActivity(MainActivity::class.java).setup(kept)
        clock.settle()
    }

    /** The user turns the phone, for which Android makes a new window. */
    fun turn() {
        val isWide = app.resources.configuration.orientation == ORIENTATION_LANDSCAPE
        RuntimeEnvironment.setQualifiers(if (isWide) "+port" else "+land")
        val _ = window.configurationChange().visible()
        clock.settle()
        // Gives the new window the focus
        finger.screen()
        clock.pass(1.seconds)
    }

    /** Whether the cover of [title] is drawn in the list on the screen: all there are are black. */
    fun hasCover(title: String): Boolean {
        val screen = window.get().window
        val picture = createBitmap(screen.decorView.width, screen.decorView.height)
        PixelCopy.request(screen, picture, { check(it == PixelCopy.SUCCESS) }, Handler(Looper.getMainLooper()))
        clock.settle()
        val (x, y) = finger.cover(title)
        return picture[x.toInt(), y.toInt()].luminance < DARK
    }

    /** The user leaves the app and comes back by a notification or shortcut with [action]. */
    fun comeBy(action: String) = leave { val _ = window.newIntent(Intent(action)) }

    /** The user leaves the app for [time] and comes back; [meanwhile] at the end of it. */
    fun leave(time: Duration = 1.seconds, meanwhile: () -> Unit) {
        finger.leave()
        val _ = window.pause().stop()
        clock.pass(time)
        meanwhile()
        // It starts it too. Started twice, the app would never be left again
        val _ = window.restart().resume()
        // A slow phone gives the window the focus only then
        clock.pass(1.seconds)
        finger.screen()
    }

    fun hold(words: String) = finger.hold(words)
    fun swipe(by: Float) = finger.swipe(by)
    fun write(text: String, into: String = "") = finger.write(text, into)
    fun tapAndWrite(words: String, text: String, into: String) = finger.tapAndWrite(words, text, into)
    fun writeAndGoOn(text: String, into: String) = finger.writeAndGoOn(text, into)
    fun says(words: String) = finger.says(words)
    fun hasDarkClock() = finger.hasDarkClock()
    fun height(words: String) = finger.height(words)
    fun drag(by: Float, meanwhile: () -> Unit) = finger.drag(by, meanwhile)

    /** Where those of [titles] that are in sight begin, in the order they are read in. */
    fun places(titles: List<String>): List<Pair<String, Offset>> = titles.filter(::says)
        .map { it to finger.corner(it) }.sortedWith(compareBy({ it.second.y }, { it.second.x }))

    /** The screen opened over the app since this was last asked. */
    fun opened(): String? = shadowOf(app).nextStartedActivity?.component?.className

    /** The reader a tap has just opened, over the app's own window. */
    fun goToReader(): ReaderActivity {
        val intent = shadowOf(app).nextStartedActivity!!
        val _ = window.pause()
        val reader = Robolectric.buildActivity(ReaderActivity::class.java, intent).setup().get()
        clock.settle()
        finger.screen()
        return reader
    }

    /** The phone loses its connection, or has it again; not [isUsable] is one that leads nowhere yet. */
    fun connect(isOnline: Boolean, isUsable: Boolean = isOnline) {
        if (isOnline) offline.delete() else offline.createNewFile()
        connect(app, isOnline, isUsable)
        clock.settle()
    }

    private fun connect(app: Application, isOnline: Boolean, isUsable: Boolean = isOnline) {
        sites.isOnline = isUsable
        Shadow.extract<PhoneNetwork>(app.connectivityManager).connect(isOnline, isUsable)
    }

    /** Has the library updated: [chapters] of the series at [url] are new. */
    fun update(url: String, vararg chapters: Int) {
        ShelfSource.new[url] = chapters.toList()
        // It may have shown its notification and still be at work: another isn't started then, which nobody is told
        until("the end of the last update") { runBlocking { !app.workManager.isRunning(LibraryUpdateWorker.TAG) } }
        check(runBlocking { LibraryUpdateWorker.startNow(app.workManager) }) { "Not started, as one runs" }
        until("notification of $url") { notice(url) != null }
    }

    /** The button on the notification about the series at [url]. */
    private fun notice(url: String): PendingIntent? = app.notificationManager.activeNotifications
        // Android takes the others away with the one over them
        .takeIf { all -> all.any { it.id == Notifications.ID_NEW_CHAPTERS } }.orEmpty()
        .flatMap { it.notification.actions.orEmpty().toList() }.filter { it.title == "Mark as read" }
        .map { it.actionIntent }
        .find { shadowOf(it).savedIntent.getStringArrayExtra(CHAPTERS).orEmpty().any { it.startsWith("$url/") } }

    /** Taps it. After a start its [chapters] have to be named: Android would still have the notification. */
    fun markAsRead(url: String, vararg chapters: Int) {
        val button = notice(url) ?: NotificationReceiver.markAsReadPendingBroadcast(
            app,
            Manga.create().copy(id = url.drop(1).toLong()),
            chapters.map { Chapter.create().copy(url = "$url/$it") }.toTypedArray(),
            Notifications.ID_NEW_CHAPTERS,
        )
        button.send()
        until("no notification") { notice(url) == null }
    }

    /** How wide the only cover is that the user gave a series, null without one. */
    fun coverWidth(): Int? =
        app.getExternalFilesDir("covers/custom")!!.listFiles().orEmpty().singleOrNull()?.let { ImageIO.read(it)?.width }

    /** The folders of the downloaded chapters, without what tells two of one name apart. */
    fun downloads(): List<String> = app.getExternalFilesDir(null)!!.walk()
        .filter { it.isDirectory && !it.name.endsWith("_tmp") && File(it, "ComicInfo.xml").exists() }
        .map { it.name.substringBefore('_') }.sorted().toList()

    /** The series folders those are in. */
    fun downloadedSeries(): Set<String> = app.getExternalFilesDir(null)!!.walk()
        .filter { File(it, "ComicInfo.xml").exists() }.map { it.parentFile!!.name }.toSet()

    /** The user puts a downloaded chapter of [series] of [ShelfSource] there, two pages of half a megabyte. */
    fun putDownload(series: String, chapter: String) = repeat(2) { page ->
        File(downloaded(series, chapter), "$page.png").apply { parentFile!!.mkdirs() }.writeBytes(ByteArray(500_000))
    }

    fun hasDownload(series: String, chapter: String): Boolean = downloaded(series, chapter).exists()

    private fun downloaded(series: String, chapter: String) =
        File(app.getExternalFilesDir(null), "downloads/Shelf (EN)/$series/$chapter")

    /** A [chapter] was read just now, as the reader says once it is left: its pages can't be shown here. */
    fun read(chapter: Long) = runBlocking {
        app.metroGraph<NotOnSourceGraph>().historyRepository.upsertHistory(
            HistoryUpdate(chapter, Clock.System.now(), 60_000),
        )
    }

    /** As [read], up to its end. */
    fun readThrough(chapter: Long) {
        val _ = runBlocking {
            app.metroGraph<NotOnSourceGraph>().chapterRepository.update(ChapterUpdate(chapter) { read = true })
        }
        read(chapter)
        clock.settle()
    }

    /** Logs in to AniList, as its page does once the user is back from there. */
    fun logIn(token: String = "token") {
        see("Library")
        val _ = MainScope().launch { graph.trackerManager.aniList.login(token) }
    }

    /** Waits until [isSo], at most for [within]. */
    fun until(what: String, within: Duration = 60.seconds, isSo: () -> Boolean) =
        clock.until(within, what = { "$what\n$this" }, isSo = isSo)

    override fun toString() = "The screen says:\n${finger.screen()}\n\nAsked:\n${sites.asked.joinToString("\n")}" +
        "\n\nSent:\n${sites.sent.joinToString("\n")}\n\nLogged:\n${logged()}"

    /** Warnings, each with what caused it but without the calls. */
    private fun logged() = ShadowLog.getLogs().filter { it.type >= Log.WARN && it.tag !in NOISE }
        .flatMap { log -> log.msg.lines().filterNot { it.startsWith("\tat") }.map { "${log.tag}: $it" } }
        .joinToString("\n")

    companion object {
        /** The app's folder on the phone, as Robolectric calls it. */
        const val FOLDER = "${BuildConfig.APPLICATION_ID}-dataDir"

        private const val CHAPTERS = "${BuildConfig.APPLICATION_ID}.NotificationReceiver.EXTRA_CHAPTER_URL"

        /** Black, also with the last of a tap's ripple on it, which runs in real time. */
        private const val DARK = 0.05f
        private val NOISE = setOf("OverlayConfig", "PackageInfo", "WindowOnBackDispatcher")

        /** The app's time starts at the real one, or after what the part before it came to. */
        fun setClock(folder: File) {
            val before = File(folder, "clock").takeIf { it.exists() }?.readText()?.toLong() ?: 0
            SystemClock.setCurrentTimeMillis(maxOf(System.currentTimeMillis(), before + 1_000))
        }
    }
}
