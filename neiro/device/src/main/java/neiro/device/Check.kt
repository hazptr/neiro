package neiro.device

import android.graphics.BitmapFactory
import android.graphics.Rect
import android.os.ParcelFileDescriptor.AutoCloseInputStream
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.Condition
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.boundsInScreen
import androidx.test.uiautomator.descendants
import org.junit.Rule
import org.junit.rules.TestWatcher
import org.junit.runner.Description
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
            folder.resolve("screen.png").writeBytes(screen())
            device.dumpWindowHierarchy(folder.resolve("screen.xml"))
            folder.resolve("asked.txt").writeText(site.asked.joinToString("\n"))
        }

        override fun finished(description: Description) = site.close()
    }

    /** What the script said for [name]. */
    protected fun handed(name: String): String =
        checkNotNull(InstrumentationRegistry.getArguments().getString(name)) { "Not told: $name" }

    /** Installs the APK at [path] on the phone, over the one that is there, and allows the app all it may ask for. */
    protected fun install(path: String) {
        val said = device.executeShellCommand("pm install -r -g $path")
        check("Success" in said) { "$path can't be installed: $said" }
    }

    /** Opens the app as from the launcher, with no page or sheet left of before, and waits until it is drawn. */
    internal fun start() {
        val entry = context.packageManager.getLaunchIntentForPackage(app)?.component
        val name = checkNotNull(entry) { "$app isn't there" }.flattenToShortString()
        val said = device.executeShellCommand("am start -W --activity-clear-task -n $name")
        check("Status: ok" in said) { "$app doesn't open: $said" }
    }

    internal fun see(words: String) {
        val _ = until("see \"$words\"") { find(words).firstOrNull() }
    }

    internal fun seeNo(words: String) {
        until("see \"$words\" gone") { Unit.takeIf { find(words).isEmpty() } }
    }

    /** Taps [words] once they stand still, those nearest to the height of [beside] if there are several. */
    internal fun tap(words: String, beside: String? = null) {
        var before: Rect? = null
        val at = until("tap \"$words\"") {
            val height = if (beside == null) 0 else find(beside).firstOrNull()?.centerY() ?: return@until null
            val now = find(words).run {
                if (beside ==
                    null
                ) {
                    firstOrNull()
                } else {
                    minByOrNull { abs(it.centerY() - height) }
                }
            }
            now.takeIf { it == before }.also { before = now }
        }
        check(device.click(at.centerX(), at.centerY()))
    }

    /** Sees the [color] in the middle of the screen. */
    protected fun seeColor(color: Int) {
        val _ = until("see the colour ${Integer.toHexString(color)}") {
            val screen = screen().let { BitmapFactory.decodeByteArray(it, 0, it.size) }
            color.takeIf { screen.getPixel(screen.width / 2, screen.height / 2) == it }
        }
    }

    /** A picture of the screen. The one of `UiAutomation` is black on some emulators. */
    private fun screen(): ByteArray =
        AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand("screencap -p")).use { it.readBytes() }

    /** Waits for [look] to bring something. The check fails without it, and says that it couldn't do [what]. */
    private fun <T : Any> until(what: String, look: () -> T?): T =
        device.wait(Condition<UiDevice, T?> { look() }, SOON.inWholeMilliseconds)
            ?: throw AssertionError("Couldn't $what. The screen says: ${shown().flatMap { it.words() }.distinct()}")

    /** Where [words] are. */
    private fun find(words: String): List<Rect> {
        val whole = Regex(words)
        return shown().filter { it.words().any(whole::matches) }.map { it.boundsInScreen() }
    }

    /** All that is seen of the window in front. */
    private fun shown(): List<AccessibilityNodeInfo> =
        instrumentation.uiAutomation.rootInActiveWindow?.descendants { it.isVisibleToUser }.orEmpty()

    private fun AccessibilityNodeInfo.words() = listOfNotNull(text, contentDescription).filter { it.isNotBlank() }

    private companion object {
        val SOON = 20.seconds
    }
}
