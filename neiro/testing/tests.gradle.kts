// The JVM that runs the unit tests of app and Neiro's modules, each of which applies this. They open the database with
// the SQLite build the app ships (androidx.sqlite's bundled driver): its JVM artifact carries the native library, put
// ahead on the test JVM's library path (neiro.db.TestDatabase)
interface NeiroArchives {
    @get:javax.inject.Inject val archives: ArchiveOperations
}
val sqliteVersion = the<VersionCatalogsExtension>().named("libs").findVersion("androidx-sqlite").get()
val nativesSync = run {
    val natives = configurations.create("neiroSqliteNatives") {
        isCanBeConsumed = false
        isTransitive = false
    }
    dependencies.add(natives.name, "androidx.sqlite:sqlite-bundled-jvm:$sqliteVersion@jar")
    val archives = objects.newInstance<NeiroArchives>().archives
    tasks.register<Sync>("neiroSqliteNatives") {
        from(natives.elements.map { jars -> jars.map { archives.zipTree(it) } }) { include("natives/**") }
        into(layout.buildDirectory.dir("neiro/sqlite"))
    }
}
val platform = run {
    val os = System.getProperty("os.name").lowercase()
    val arch = if (System.getProperty("os.arch") in setOf("aarch64", "arm64")) "arm64" else "x64"
    when {
        os.startsWith("mac") -> "osx_$arch"
        os.startsWith("windows") -> "windows_$arch"
        else -> "linux_$arch"
    }
}
val neiroSqliteLibraryPath: File = layout.buildDirectory.dir("neiro/sqlite/natives/$platform").get().asFile
extra.set("neiroSqliteLibraryPath", neiroSqliteLibraryPath)
val libraryPath = providers.systemProperty("java.library.path").orElse("").get().let { path ->
    (listOf(neiroSqliteLibraryPath.absolutePath) + path.split(File.pathSeparator).filter { it.isNotEmpty() })
        .joinToString(File.pathSeparator)
}
tasks.withType<Test>().configureEach {
    dependsOn(nativesSync)
    systemProperty("java.library.path", libraryPath)
    // Processes, not threads: tests change the app's objects and statics. More than four aren't faster
    maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4)
    // The default half gigabyte is too little for a process that runs half of the tests, as on GitHub
    maxHeapSize = "1g"
    // They end before the slower compiler pays off
    jvmArgs("-XX:TieredStopAtLevel=1", "-XX:+UseSerialGC")
    // -Pneiro.proof=1: long random runs and times, with how many runs and the first or only seed
    providers.gradleProperty("neiro.proof").orNull?.let { proof ->
        systemProperty("neiro.proof", proof)
        listOf("neiro.runs", "neiro.first", "neiro.seed").forEach { name ->
            providers.gradleProperty(name).orNull?.let { systemProperty(name, it) }
        }
        maxHeapSize = "3g"
        testLogging.showStandardStreams = true
        outputs.upToDateWhen { false }
    }
}
