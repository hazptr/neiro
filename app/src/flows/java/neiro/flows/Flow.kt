package neiro.flows

import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.experimental.LazyApplication
import org.robolectric.shadows.ShadowEnvironment
import org.robolectric.shadows.ShadowStatFs
import java.io.File
import java.lang.management.ManagementFactory
import java.nio.file.Files
import java.nio.file.Path
import kotlin.system.measureTimeMillis

/**
 * A script for the app as it runs on a phone, screens, workers and requests included. Each of its [parts] is a start of
 * the app in a process of its own, killed at the part's end; the phone's files and the lists on the [sites][Sites]
 * stay. [Run] starts them.
 */
@RunWith(FlowRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
@LazyApplication(LazyApplication.LazyLoad.ON)
@Config(
    sdk = [37],
    qualifiers = "w411dp-h914dp-xhdpi",
    shadows = [
        WallClock::class, PhoneNetwork::class, ExtensionClasses::class, RateLimit::class, PageDecoder::class,
        PageKind::class, PageTops::class,
    ],
    instrumentedPackages = ["kotlin.time"],
)
abstract class Flow {

    /** What the sites know. */
    internal abstract val comics: List<Comic>

    internal abstract val parts: List<Phone.() -> Unit>

    /** With the animations, which takes longer; also by `--animated`. */
    internal open val isAnimated = System.getProperty("neiro.flows.animated") != null

    /** [ShelfSource] is installed. */
    internal open val hasSource = true

    /** What is on the phone before the app is started for the first time. */
    internal abstract fun fill(home: Home)

    @Test
    fun run() {
        Thread.setDefaultUncaughtExceptionHandler { _, e -> end(e) }
        val folder = File(System.getProperty("neiro.flows.folder")!!)
        val part = Integer.getInteger("neiro.flows.part")!!
        Phone.setClock(folder)
        val home = File(folder, "phone")
        if (part == 0) {
            home.mkdirs()
            fill(Home(home))
        }
        val place: Path = RuntimeEnvironment.getTempDirectory().createIfNotExists("place")
        Files.createSymbolicLink(place.resolveSibling(Phone.FOLDER), home.toPath())
        val card = File(folder, "card").apply { mkdirs() }
        ShadowEnvironment.setExternalStoragePublicDirectory(card.toPath())
        ShadowStatFs.registerStats("/", DISK, DISK, DISK)
        val phone = Phone(folder, Sites(comics, File(folder, "sent")), isAnimated, hasSource)
        val up = ManagementFactory.getRuntimeMXBean().uptime
        try {
            val took = measureTimeMillis { parts[part](phone) }
            println("App up after $up ms, part $part took $took ms, for the app ${phone.clock.now - phone.start}")
        } catch (e: Throwable) {
            println(phone)
            end(e)
        }
        File(folder, "clock").writeText("${(phone.clock.now + phone.isOffFor).inWholeMilliseconds}")
        // As Android kills it: nothing is closed or stored any more
        Runtime.getRuntime().halt(if (part == parts.lastIndex) Run.DONE else Run.NEXT)
    }

    private fun end(e: Throwable) {
        e.printStackTrace(System.out)
        System.out.flush()
        Runtime.getRuntime().halt(Run.FAILED)
    }

    internal companion object {
        /** 4 GB, in blocks. */
        private const val DISK = 1_000_000
    }
}
