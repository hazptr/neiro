package neiro.flows

import java.io.File
import java.nio.file.Files
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteRecursively
import kotlin.system.exitProcess
import kotlin.time.TimeSource

/**
 * Runs the flows, those named or all, [JOBS] at once, each start of the app in a process of its own; a line for each.
 * `./gradlew neiroFlows --args="TrackAfterNoAnswerFlow --times 50 --jobs 4"`, see TESTING.md. `--keep`
 * leaves the files of those that passed too, `--animated` runs them [with the animations][Flow.isAnimated].
 */
@OptIn(ExperimentalPathApi::class)
object Run {
    /** What a process says of its part. */
    const val DONE = 0
    const val FAILED = 1
    const val NEXT = 2

    /** A process takes up to 1 GB. */
    private const val JOBS = 3

    @JvmStatic
    fun main(args: Array<String>) {
        fun number(name: String) = args.indexOf(name).takeIf { it >= 0 }?.let { args[it + 1].toInt() }
        val all = all()
        val names = args.takeWhile { !it.startsWith("--") }.ifEmpty { all }
        val unknown = names - all.toSet()
        require(unknown.isEmpty()) { "No flow $unknown, there are ${all.sorted().joinToString()}" }
        listOf("keep", "animated").filter { "--$it" in args }.forEach { System.setProperty("neiro.flows.$it", "") }
        // Stopped with this
        Runtime.getRuntime().addShutdownHook(Thread { ProcessHandle.current().descendants().forEach { it.destroy() } })
        val pool = Executors.newFixedThreadPool(number("--jobs") ?: JOBS)
        val began = TimeSource.Monotonic.markNow()
        val runs = List(number("--times") ?: 1) { names }.flatten()
            .map { name -> name to pool.submit(Callable { run(name) }) }
        val failed = runs.filter { (_, run) -> !run.get() }.map { it.first }
        println("${runs.size - failed.size} of ${runs.size} passed in ${began.elapsedNow().inWholeSeconds} s")
        if (failed.isNotEmpty()) println("Failed: ${failed.joinToString()}")
        exitProcess(if (failed.isEmpty()) DONE else FAILED)
    }

    private fun all() = System.getProperty("java.class.path").split(File.pathSeparator)
        .flatMap { File(it, "neiro/flows").list().orEmpty().toList() }
        .filter { it.endsWith("Flow.class") && it != "Flow.class" }.map { it.removeSuffix(".class") }

    private fun run(name: String): Boolean {
        val folder = Files.createTempDirectory("flow").toFile()
        // Killed processes leave their files, so those go here. Only Robolectric's fonts are for all
        val fonts = File(System.getProperty("java.io.tmpdir"), "robolectric-nativeruntime-assets").apply { mkdirs() }
        Files.createSymbolicLink(File(folder, "tmp").apply { mkdirs() }.resolve(fonts.name).toPath(), fonts.toPath())
        val began = TimeSource.Monotonic.markNow()
        var part = 0
        while (true) {
            val log = File(folder, "log$part")
            val code = start(name, part, folder, log)
            if (code == NEXT) {
                part++
                continue
            }
            val hasPassed = code == DONE
            val what = if (hasPassed) "passed" else "FAILED in part $part, its files are in $folder"
            val said = if (hasPassed) emptyList() else log.readLines().filterNot { FRAMEWORK in it }
            // In one go: others are running
            println((listOf("$name $what, ${began.elapsedNow().inWholeSeconds} s") + said).joinToString("\n"))
            // Not what the links lead to
            if (hasPassed && !KEEPS) folder.toPath().deleteRecursively()
            return hasPassed
        }
    }

    private fun start(name: String, part: Int, folder: File, log: File): Int = ProcessBuilder(
        "${System.getProperty("java.home")}/bin/java", "@build/neiro/flows.args", "-XX:TieredStopAtLevel=1",
        // Robolectric reads pictures from files through it
        "--add-opens=java.base/java.io=ALL-UNNAMED",
        // All waits stand on the main thread, see AppClock
        "-Dkotlinx.coroutines.main.delay=true",
        // No other site can be found
        "-Djdk.net.hosts.file=${File(folder, "hosts").apply { writeText("127.0.0.1 localhost\n") }}",
        *System.getProperties().filterKeys { "$it".startsWith("neiro.") }.map { (name, value) -> "-D$name=$value" }
            .toTypedArray(),
        "-Djava.io.tmpdir=$folder/tmp",
        "-Dneiro.flows.folder=$folder",
        "-Dneiro.flows.part=$part",
        "org.junit.runner.JUnitCore",
        "neiro.flows.$name",
    ).redirectErrorStream(true).redirectOutput(log).start().waitFor()

    private val FRAMEWORK = Regex("""^\s+at (java|jdk|org\.junit|org\.robolectric|androidx\.compose)""")
    private val KEEPS get() = System.getProperty("neiro.flows.keep") != null
}
