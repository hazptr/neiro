package neiro.device

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.Rect
import android.os.ParcelFileDescriptor.AutoCloseInputStream
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.graphics.createBitmap
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.Condition
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.boundsInScreen
import androidx.test.uiautomator.descendants
import org.junit.Rule
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.time.Duration.Companion.seconds

/**
 * Something the app must do on a real phone. A check does what a user can and goes by the words on the screen, each a
 * regular expression for all of a text or of what TalkBack says. `scripts/check-device` runs it and hands it the app.
 */
abstract class Check {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    internal val device: UiDevice = UiDevice.getInstance(instrumentation)

    /** That of the checks' own process. */
    internal val context = instrumentation.context

    /** The app's package. */
    internal val app = handed("app")

    protected val site = Site()

    /** `scripts/check-device` fetches what is kept here. */
    @get:Rule
    val onFailure = object : TestWatcher() {
        override fun failed(e: Throwable, description: Description) {
            val folder = checkNotNull(context.getExternalFilesDir(null))
            folder.resolve("asked.txt").writeText(site.asked.joinToString("\n"))
            device.dumpWindowHierarchy(folder.resolve("screen.xml"))
            folder.resolve("screen.png").outputStream().use { screen().compress(Bitmap.CompressFormat.PNG, 100, it) }
        }

        override fun finished(description: Description) = site.close()
    }

    /** What the script said for [name]. */
    protected fun handed(name: String): String =
        checkNotNull(InstrumentationRegistry.getArguments().getString(name)) { "Not told: $name" }

    /** Installs the APK at [path] on the phone, over the one that is there, and allows the app all it may ask for. */
    protected fun install(path: String) {
        // Android tells others that the app is there only after it said "Success". One started before that was stopped again
        val told = CountDownLatch(1)
        val listener = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.data?.schemeSpecificPart == app) told.countDown()
            }
        }
        val added = IntentFilter(Intent.ACTION_PACKAGE_ADDED).apply { addDataScheme("package") }
        val _ = context.registerReceiver(listener, added)
        // In a shell, as only what isn't an error is heard from here. It gets words without spaces
        val line = "(pm install -r -g $path)2>&1".replace(" ", "\${IFS}")
        val said = device.executeShellCommand("sh -c $line")
        check("Success" in said) { "$path can't be installed: $said" }
        check(told.await(SOON.inWholeSeconds, TimeUnit.SECONDS)) { "Android doesn't say that $app is there" }
        context.unregisterReceiver(listener)
    }

    /** Opens the app as from the launcher, with no page or sheet left of before, and waits until it is drawn. */
    internal fun start() {
        val entry = context.packageManager.getLaunchIntentForPackage(app)?.component
        val name = checkNotNull(entry) { "$app isn't there" }.flattenToShortString()
        // It waits for good when the app dies before it is drawn
        val said = device.executeShellCommand(
            "timeout ${SOON.inWholeSeconds} am start -W --activity-clear-task -n $name",
        )
        check("Status: ok" in said) { "$app doesn't open: $said" }
    }

    internal fun see(words: String) {
        val _ = until("see \"$words\"") { find(words)?.firstOrNull() }
    }

    /** Whether [words] are there, without waiting for them. */
    internal fun shows(words: String) = find(words)?.isNotEmpty() == true

    internal fun seeNo(words: String) {
        until("see \"$words\" gone") { Unit.takeIf { find(words)?.isEmpty() == true } }
    }

    /** Taps [words] once they stand still and take a tap, those nearest to the height of [beside] if there are several. */
    internal fun tap(words: String, beside: String? = null, of: String = app) {
        var before: Rect? = null
        val at = until("tap \"$words\"") {
            val height = beside?.let { find(it, of)?.firstOrNull()?.centerY() ?: return@until null }
            val all = named(words, of)?.filter { it.takesTaps() }?.map { it.boundsInScreen() }
            val now = if (height == null) all?.firstOrNull() else all?.minByOrNull { abs(it.centerY() - height) }
            now.takeIf { it == before }.also { before = now }
        }
        check(device.click(at.centerX(), at.centerY()))
    }

    /** The page of the site in the middle of the screen, if one is there. */
    internal fun seen(): Seen? = Ruler.read(screen())

    /** What is [seen] once it stands still; after a touch, something else than [before] it. */
    internal fun rest(before: Seen? = null): Seen {
        var last: Seen? = null
        return until("see pages that stand still") {
            val now = seen()
            now.takeIf { it == last && it != before }.also { last = now }
        }
    }

    /** A picture of the screen. The one of `UiAutomation` is black on some emulators, and a PNG takes longer. */
    private fun screen(): Bitmap =
        AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand("screencap")).channel.use { said ->
            val (width, height, _, colors) = said.next(16).asIntBuffer().let { head -> List(4) { head.get() } }
            val space = ColorSpace.get(if (colors == 2) ColorSpace.Named.DISPLAY_P3 else ColorSpace.Named.SRGB)
            createBitmap(width, height, colorSpace = space)
                .apply { copyPixelsFromBuffer(said.next(4 * width * height)) }
        }

    private fun FileChannel.next(bytes: Int): ByteBuffer {
        val read = ByteBuffer.allocateDirect(bytes).order(ByteOrder.LITTLE_ENDIAN)
        do {
            val more = read(read)
        } while (more > 0)
        read.flip()
        return read
    }

    /** Waits for [look] to bring something. The check fails without it, and says that it couldn't do [what]. */
    protected fun <T : Any> until(what: String, look: () -> T?): T =
        device.wait(Condition<UiDevice, T?> { look() }, SOON.inWholeMilliseconds)
            ?: throw AssertionError("Couldn't $what. ${screenSays()}")

    /** Where [words] are, or null while the app they are [of] isn't in front. */
    internal fun find(words: String, of: String = app): List<Rect>? = named(words, of)?.map { it.boundsInScreen() }

    private fun named(words: String, of: String): List<AccessibilityNodeInfo>? {
        val whole = Regex(words)
        return front()?.takeIf { it.packageName == of }?.shown()?.filter { it.words().any(whole::matches) }
    }

    /** A button's words are always enabled: the button around them tells whether it is. */
    private fun AccessibilityNodeInfo.takesTaps() = generateSequence(this) { it.parent }.all { it.isEnabled }

    private fun screenSays(): String {
        val front = front() ?: return "Android names no window in front"
        return "The screen of ${front.packageName} says: ${front.shown().flatMap { it.words() }.distinct()}"
    }

    /** The window in front, of whichever app. */
    internal fun front(): AccessibilityNodeInfo? = instrumentation.uiAutomation.rootInActiveWindow

    internal fun AccessibilityNodeInfo.shown() = descendants { it.isVisibleToUser }

    private fun AccessibilityNodeInfo.words() = listOfNotNull(text, contentDescription).filter { it.isNotBlank() }

    private companion object {
        val SOON = 20.seconds
    }
}
