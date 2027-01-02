package neiro.pictures

import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.system.exitProcess
import kotlin.time.TimeSource

/**
 * Draws screens, those named or all, in a few processes beside each other, and puts them on [sheets][sheets]. With
 * `--against` also what changed since pictures kept from before.
 * `./gradlew neiroPictures --args="home series --only phone-ltr --against app/build/before --jobs 2"`, see TESTING.md.
 */
object Run {
    /** Beside each other. */
    private const val JOBS = 3

    /** Processes for all screens, as each grows with what it has drawn: this many stay under 2 GB. */
    private const val PARTS = 36

    @JvmStatic
    fun main(args: Array<String>) {
        fun option(name: String) = args.indexOf(name).takeIf { it >= 0 }?.let { args[it + 1] }
        val asked = args.takeWhile { !it.startsWith("--") }
        // Their folders are deleted below. Whether there are such screens only [Pictures] can tell
        require(asked.all { NAME.matches(it) }) { "Not names of screens: $asked" }
        val out = File("build/neiro/pictures").absoluteFile
        // From the project's folder; this runs in the app's
        val before = option("--against")?.let { File("..").canonicalFile.resolve(it) }
        require(before == null || (before.isDirectory && before != out)) { "$before isn't a folder of pictures kept" }
        // Stopped with this
        Runtime.getRuntime().addShutdownHook(Thread { ProcessHandle.current().descendants().forEach { it.destroy() } })

        // Those of screens that weren't asked for stay
        val old = if (asked.isEmpty()) listOf(out) else asked.map(out::resolve)
        old.forEach { it.deleteRecursively() }
        out.listFiles { it.name.startsWith("findings-") }.orEmpty().forEach { it.delete() }
        val began = TimeSource.Monotonic.markNow()
        draw(asked, option("--only").orEmpty(), option("--jobs")?.toInt() ?: JOBS, out)
        println("Drawn in ${began.elapsedNow().inWholeSeconds} s: $out")

        val names = asked.ifEmpty { out.list { file, name -> File(file, name).isDirectory }!!.sorted() }
        val findings = out.listFiles { it.name.startsWith("findings-") }!!.flatMap { it.readLines() }
            .map { it.split('\t') }.map { (screen, shot, kind, text) -> Finding(screen, shot, kind, text) }
        // The same words in many shots, or with another number, are one
        findings.groupBy { Triple(it.screen, it.kind, NUMBER.replace(it.text, "#")) }
            .entries.sortedWith(compareBy({ it.key.first }, { it.key.second }, { -it.value.size }))
            .forEach { (what, all) ->
                println("${what.first}  ${what.second}  ${what.third.take(90)}  [${all.size}: ${all.first().shot}]")
            }
        sheets(out, names, findings)
        if (before != null) changes(before, out, names)
        println("Done in ${began.elapsedNow().inWholeSeconds} s")
    }

    private fun draw(asked: List<String>, only: String, jobs: Int, out: File) {
        val pool = Executors.newFixedThreadPool(jobs)
        val count = if (asked.isEmpty()) PARTS else jobs
        val parts = List(count) { part ->
            pool.submit(
                Callable {
                    val process = ProcessBuilder(
                        "${System.getProperty("java.home")}/bin/java",
                        "@build/neiro/pictures.args",
                        "-Dneiro.pictures=$out",
                        "-Dneiro.pictures.screens=${asked.joinToString(",")}",
                        "-Dneiro.pictures.shots=$only",
                        "-Dneiro.pictures.part=$part/$count",
                        "org.junit.runner.JUnitCore",
                        "neiro.pictures.Pictures",
                    ).redirectErrorStream(true).start()
                    val said = process.inputStream.bufferedReader().readLines()
                    process.waitFor() to said
                },
            )
        }.map { it.get() }
        pool.shutdown()
        parts.flatMap { it.second }.filter { " logged " in it || it.startsWith("Still moving") }.distinct()
            .forEach(::println)
        val failed = parts.firstOrNull { it.first != 0 } ?: return
        println("Drawing ended with exit code ${failed.first}")
        println(failed.second.filterNot { FRAMEWORK in it }.take(60).joinToString("\n"))
        exitProcess(1)
    }

    private val NAME = Regex("[a-z0-9-]+")
    private val NUMBER = Regex("[0-9]+")
    private val FRAMEWORK = Regex("""^\s+at (java|jdk|org\.junit|org\.robolectric|androidx\.compose)""")
}

/** What [findings] say of one picture. */
internal class Finding(val screen: String, val shot: String, val kind: String, val text: String)
