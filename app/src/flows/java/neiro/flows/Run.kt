package neiro.flows

import java.io.File
import java.nio.file.Files
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.system.exitProcess
import kotlin.time.TimeSource

/**
 * Runs the flows, each start of the app in a process of its own:
 * `java @build/neiro/flows.args neiro.flows.Run [name...] [--times 50] [--jobs 4]`, in the app's folder.
 */
object Run {
    /** What a process says of its part. */
    const val DONE = 0
    const val FAILED = 1
    const val NEXT = 2

    @JvmStatic
    fun main(args: Array<String>) {
        fun number(name: String) = args.indexOf(name).takeIf { it >= 0 }?.let { args[it + 1].toInt() } ?: 1
        val names = args.takeWhile { !it.startsWith("--") }.ifEmpty { all() }
        val pool = Executors.newFixedThreadPool(number("--jobs"))
        val began = TimeSource.Monotonic.markNow()
        val runs = List(number("--times")) { names }.flatten().map { name -> pool.submit(Callable { run(name) }) }
        val failed = runs.count { !it.get() }
        println("${runs.size - failed} of ${runs.size} passed in ${began.elapsedNow().inWholeSeconds} s")
        exitProcess(if (failed == 0) DONE else FAILED)
    }

    private fun all() = System.getProperty("java.class.path").split(File.pathSeparator)
        .flatMap { File(it, "neiro/flows").list().orEmpty().toList() }
        .filter { it.endsWith("Flow.class") && it != "Flow.class" }.map { it.removeSuffix(".class") }

    private fun run(name: String): Boolean {
        val folder = Files.createTempDirectory("flow").toFile()
        val began = TimeSource.Monotonic.markNow()
        var part = 0
        while (true) {
            val log = File(folder, "log$part")
            val code = start(name, part, folder, log)
            if (code == NEXT) {
                part++
                continue
            }
            println("$name ${if (code == DONE) "passed" else "FAILED in part $part"}, ${began.elapsedNow().inWholeMilliseconds} ms")
            if (code != DONE) log.readLines().filterNot { FRAMEWORK in it }.forEach(::println) else if (!KEEPS) folder.deleteRecursively()
            return code == DONE
        }
    }

    private fun start(name: String, part: Int, folder: File, log: File): Int = ProcessBuilder(
        "java", "-Xmx1500m", "-XX:TieredStopAtLevel=1", "--enable-native-access=ALL-UNNAMED",
        // All waits stand on the main thread, see AppClock
        "-Dkotlinx.coroutines.main.delay=true",
        // No other site can be found
        "-Djdk.net.hosts.file=${File(folder, "hosts").apply { writeText("127.0.0.1 localhost\n") }}",
        *System.getProperties().filterKeys { "$it".startsWith("neiro.") }.map { (name, value) -> "-D$name=$value" }
            .toTypedArray(),
        "-Dneiro.flows.folder=$folder",
        "-Dneiro.flows.part=$part",
        "@build/neiro/flows.args",
        "org.junit.runner.JUnitCore",
        "neiro.flows.$name",
    ).redirectErrorStream(true).redirectOutput(log).start().waitFor()

    private val FRAMEWORK = Regex("""^\s+at (java|jdk|org\.junit|org\.robolectric|androidx\.compose)""")
    private val KEEPS = System.getProperty("neiro.flows.keep") != null
}
