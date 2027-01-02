import com.android.build.api.variant.ApplicationVariant
import com.android.build.api.variant.BuildConfigField
import com.google.firebase.crashlytics.buildtools.gradle.CrashlyticsExtension
import mihon.gradle.Config
import mihon.gradle.getCurrentTime
import mihon.gradle.getLatestCommitCount
import mihon.gradle.getLatestCommitSha
import mihon.gradle.getLatestCommitTime
import mihon.gradle.tasks.ReplaceShortcutsPlaceholderTask
import java.io.FileInputStream
import java.util.Properties

plugins {
    alias(mihonx.plugins.android.application)
    alias(mihonx.plugins.compose)
    alias(mihonx.plugins.spotless)

    alias(libs.plugins.metro)
    alias(libs.plugins.aboutLibraries)
    alias(libs.plugins.androidx.baselineProfile)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.apollo)
}

if (Config.includeTelemetry) {
    pluginManager.apply {
        apply(libs.plugins.google.services.get().pluginId)
        apply(libs.plugins.firebase.crashlytics.get().pluginId)
    }
}

val keystorePropertiesFile = layout.settingsDirectory.file("keystore.properties").asFile

android {
    namespace = "eu.kanade.tachiyomi"

    defaultConfig {
        applicationId = "app.mihon"

        versionCode = 41
        versionName = "0.21.3"

        buildConfigField("boolean", "TELEMETRY_INCLUDED", "${Config.includeTelemetry}")
        buildConfigField("boolean", "UPDATER_ENABLED", "${Config.enableUpdater}")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    if (System.getenv("MIHON_GITHUB_RELEASE").toBoolean()) {
        signingConfigs {
            named("debug") {
                storeFile = file(System.getenv("storeFile"))
                storePassword = System.getenv("storePassword")
                keyAlias = System.getenv("keyAlias")
                keyPassword = System.getenv("keyPassword")
            }
        }
    } else if (keystorePropertiesFile.exists()) {
        val keystoreProperties = FileInputStream(keystorePropertiesFile).use { Properties().apply { load(it) } }

        signingConfigs {
            named("debug") {
                storeFile = file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        val debug = getByName("debug") {
            applicationIdSuffix = ".dev"
            isPseudoLocalesEnabled = true
        }
        val release = getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true

            signingConfig = debug.signingConfig

            isProfileable = true

            proguardFiles("proguard-android-optimize.txt", "proguard-rules.pro")
        }

        val commonMatchingFallbacks = listOf(release.name)

        create("foss") {
            initWith(release)

            applicationIdSuffix = ".foss"

            matchingFallbacks.addAll(commonMatchingFallbacks)
        }
        create("nightly") {
            initWith(release)

            applicationIdSuffix = ".debug"

            matchingFallbacks.addAll(commonMatchingFallbacks)
        }
        create("benchmark") {
            initWith(release)

            versionNameSuffix = "-benchmark"
            applicationIdSuffix = ".benchmark"

            matchingFallbacks.addAll(commonMatchingFallbacks)
        }

        if (Config.includeTelemetry) {
            configureEach {
                configure<CrashlyticsExtension> {
                    mappingFileUploadEnabled = Config.uploadCrashlyticsMapping
                }
            }
        }
    }

    sourceSets {
        getByName("nightly").res.directories.add("src/debug/res")
        getByName("benchmark").res.directories.add("src/debug/res")
    }

    splits {
        abi {
            isEnable = true
            isUniversalApk = true
            reset()
            include("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
        }
    }

    packaging {
        jniLibs {
            keepDebugSymbols += listOf(
                "libandroidx.graphics.path",
                "libarchive-jni",
                "libconscrypt_jni",
                "libimagedecoder",
                "libquickjs",
                "libsqlite3x",
            )
                .map { "**/$it.so" }
        }
        resources {
            excludes += setOf(
                "kotlin-tooling-metadata.json",
                "LICENSE.txt",
                "META-INF/**/*.properties",
                "META-INF/**/LICENSE.txt",
                "META-INF/*.properties",
                "META-INF/*.version",
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE",
                "META-INF/NOTICE",
                "META-INF/README.md",
            )
        }
    }

    dependenciesInfo {
        includeInApk = Config.includeDependencyInfo
        includeInBundle = Config.includeDependencyInfo
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
        aidl = true
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

kotlin {
    compilerOptions {
        freeCompilerArgs.addAll(
            "-opt-in=androidx.compose.animation.ExperimentalAnimationApi",
            "-opt-in=androidx.compose.animation.graphics.ExperimentalAnimationGraphicsApi",
            "-opt-in=androidx.compose.foundation.ExperimentalFoundationApi",
            "-opt-in=androidx.compose.foundation.layout.ExperimentalLayoutApi",
            "-opt-in=androidx.compose.material3.ExperimentalMaterial3Api",
            "-opt-in=androidx.compose.material3.ExperimentalMaterial3ExpressiveApi",
            "-opt-in=androidx.compose.ui.ExperimentalComposeUiApi",
            "-opt-in=coil3.annotation.ExperimentalCoilApi",
            "-opt-in=kotlinx.coroutines.ExperimentalCoroutinesApi",
            "-opt-in=kotlinx.coroutines.FlowPreview",
            "-opt-in=kotlinx.coroutines.InternalCoroutinesApi",
            "-opt-in=kotlinx.serialization.ExperimentalSerializationApi",
        )
    }
}

baselineProfile {
    baselineProfileOutputDir = "baselineProfiles"
    mergeIntoMain = true
}

dependencies {
    baselineProfile(projects.baselineProfile)

    implementation(projects.i18n)
    implementation(projects.icons.customMaterialSymbols)
    implementation(projects.icons.materialSymbols)
    implementation(projects.icons.simpleIcons)
    implementation(projects.core.archive)
    implementation(projects.core.common)
    implementation(projects.core.metro)
    implementation(projects.core.navigation)
    implementation(projects.coreMetadata)
    implementation(projects.sourceApi)
    implementation(projects.sourceLocal)
    implementation(projects.data)
    implementation(projects.domain)
    implementation(projects.presentationCore)
    implementation(projects.presentationWidget)
    implementation(projects.telemetry)

    // Compose
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.animation)
    implementation(libs.androidx.compose.animationGraphics)
    debugImplementation(libs.androidx.compose.uiTooling)
    implementation(libs.androidx.compose.uiToolingPreview)
    implementation(libs.androidx.compose.uiUtil)
    implementation(libs.androidx.navigationEvent)

    implementation(libs.androidx.interpolator)

    implementation(libs.androidx.paging.runtime)
    implementation(libs.androidx.paging.compose)

    implementation(libs.kotlin.reflect)

    implementation(libs.bundles.kotlinx.coroutines)

    implementation(libs.kotlinx.datetime)

    // AndroidX libraries
    implementation(libs.androidx.annotation)
    implementation(libs.androidx.appCompat)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.constraintLayout)
    implementation(libs.androidx.core)
    implementation(libs.androidx.coreSplashScreen)
    implementation(libs.androidx.recyclerView)
    implementation(libs.androidx.viewPager)
    implementation(libs.androidx.profileInstaller)

    implementation(libs.bundles.androidx.lifecycle)
    implementation(libs.bundles.androidx.navigation3)

    // Job scheduling
    implementation(libs.androidx.work)

    // RxJava
    implementation(libs.rxJava)

    // Networking
    implementation(libs.bundles.okhttp)
    implementation(libs.okio)
    implementation(libs.conscrypt) // TLS 1.3 support for Android < 10

    // Data serialization (JSON, protobuf, xml)
    implementation(libs.bundles.serialization)

    // HTML parser
    implementation(libs.jsoup)

    // Disk
    implementation(libs.unifile)

    // Preferences
    implementation(libs.androidx.preference)

    // Dependency injection
    implementation(libs.injekt)
    implementation(libs.metro.runtime)
    implementation(libs.metrox.viewmodel)
    implementation(libs.metrox.viewmodel.compose)

    // Image loading
    implementation(libs.bundles.coil)
    implementation(libs.subsamplingScaleImageView) {
        exclude(module = "image-decoder")
    }
    implementation(libs.image.decoder)

    implementation(libs.webgpuviewer)

    // UI libraries
    implementation(libs.material)
    implementation(libs.photoView)
    implementation(libs.directionalViewPager) {
        exclude(group = "androidx.viewpager", module = "viewpager")
    }
    implementation(libs.composeRichEditor)
    implementation(libs.aboutLibraries.compose)
    implementation(libs.composeMaterialMotion)
    implementation(libs.swipe)
    implementation(libs.composeWebview)
    implementation(libs.composeGrid)
    implementation(libs.reorderable)
    implementation(libs.bundles.markdown)
    implementation(libs.materialKolor)

    // Logging
    implementation(libs.logcat)

    // Shizuku
    implementation(libs.bundles.shizuku)

    // String similarity
    implementation(libs.stringSimilarity)

    // GraphQL generation
    implementation(libs.apollo)
    implementation(libs.apollo.adapters)

    // Tests
    testImplementation(libs.bundles.test)
    testRuntimeOnly(libs.junit.platform.launcher)

    // For detecting memory leaks; see https://square.github.io/leakcanary/
    // debugImplementation(libs.leakCanary.android)
    implementation(libs.leakCanary.plumber)

    testImplementation(libs.kotlinx.coroutines.test)
}

apollo {
    val schemaBasePath = "src/main/graphql/mihon/graphql"
    service("anilist") {
        packageName.set("mihon.graphql.anilist")
        val srcDir = "$schemaBasePath/anilist"
        srcDir(file(srcDir))

        introspection {
            endpointUrl.set("https://graphql.anilist.co")
            schemaFile.set(file("$srcDir/anilist.graphqls"))
        }

        // ISO 3166-1 alpha-2 country code
        mapScalarToKotlinString("CountryCode")
    }

    service("kitsu") {
        packageName.set("mihon.graphql.kitsu")
        val srcDir = "$schemaBasePath/kitsu"
        srcDir(file(srcDir))
        android.defaultConfig.versionCode

        introspection {
            // Kitsu doesn't like requests without a UA
            headers.put(
                "User-Agent",
                "Mihon v${android.defaultConfig.versionName} (${android.defaultConfig.applicationId})",
            )
            endpointUrl.set("https://kitsu.app/api/graphql")
            schemaFile.set(file("$srcDir/kitsu.graphqls"))
        }

        // A date, expressed as an ISO8601 string
        mapScalarToKotlinString("Date")
        // An ISO 8601-encoded datetime
        mapScalar("ISO8601DateTime", "kotlin.time.Instant", "com.apollographql.adapter.core.KotlinInstantAdapter")
        // A loose key-value map in GraphQL
        mapScalar(
            "Map",
            "kotlin.collections.Map<String, Any?>",
            "mihon.graphql.kitsu.adapter.KitsuMapAdapter",
        )
    }

    service("shikimori") {
        packageName.set("mihon.graphql.shikimori")
        val srcDir = "$schemaBasePath/shikimori"
        srcDir(file(srcDir))

        introspection {
            endpointUrl.set("https://shikimori.io/api/graphql")
            schemaFile.set(file("$srcDir/shikimori.graphqls"))
        }

        // An ISO 8601-encoded date
        mapScalarToKotlinString("ISO8601Date")
    }

    service("suwayomi") {
        packageName.set("mihon.graphql.suwayomi")
        val srcDir = "$schemaBasePath/suwayomi"
        srcDir(file(srcDir))

        introspection {
            endpointUrl.set("http://localhost:4567/api/graphql")
            schemaFile.set(file("$srcDir/suwayomi.graphqls"))
        }
    }
}

val latestCommitCount = getLatestCommitCount()
val latestCommitSha = getLatestCommitSha()
val latestCommitTime = getLatestCommitTime()
val currentTime = getCurrentTime()

fun ApplicationVariant.buildConfigField(type: String, name: String, value: Provider<String>) {
    buildConfigFields?.put(name, value.map { BuildConfigField(type, it, null) })
}

androidComponents {
    onVariants { variant ->
        val isUnstableBuild = variant.buildType == "debug" || variant.buildType == "nightly"
        val buildTime = if (isUnstableBuild) currentTime else latestCommitTime

        variant.buildConfigField("String", "COMMIT_COUNT", latestCommitCount.map { "\"$it\"" })
        variant.buildConfigField("String", "COMMIT_SHA", latestCommitSha.map { "\"$it\"" })
        variant.buildConfigField("String", "BUILD_TIME", buildTime.map { "\"$it\"" })

        if (isUnstableBuild) {
            variant.outputs.forEach { output ->
                val versionName = output.versionName.get()
                output.versionName.set(latestCommitCount.map { "$versionName-$it" })
            }
        }
    }

    onVariants { variant ->
        val resSource = variant.sources.res ?: return@onVariants

        val variantName = variant.name.replaceFirstChar { it.uppercase() }
        val replaceShortcutsPlaceholderTask = tasks.register<ReplaceShortcutsPlaceholderTask>(
            "replace${variantName}ShortcutPlaceholder",
        ) {
            applicationId.set(variant.applicationId)
            shortcutsFile.set(projectDir.resolve("src/main/shortcuts.xml"))
        }
        resSource.addGeneratedSourceDirectory(replaceShortcutsPlaceholderTask) { it.outputDir }
    }

    onVariants(selector().withFlavor("default" to "standard")) {
        // Only excluding in standard flavor because this breaks
        // Layout Inspector's Compose tree
        it.packaging.resources.excludes.add("META-INF/*.version")
    }
}

// Neiro: the app's identity and version, layered on Mihon's. Kept in one block at the end of the file so
// Mihon's own edits above, such as version bumps, merge without touching it.
fun neiroProperty(name: String) =
    providers.fileContents(layout.settingsDirectory.file("neiro.properties")).asText.map { text ->
        text.lineSequence().first { it.startsWith("$name=") }.substringAfter('=').trim().toInt()
    }.get()
val neiroRelease = neiroProperty("release")
val neiroNext = neiroProperty("next")

android {
    defaultConfig {
        applicationId = "app.neiro"
        // Android 10; Mihon's is lower
        minSdk = 29
        // versionCode is Mihon's times 100 plus the Neiro release, so it keeps rising across Mihon bumps
        versionCode = versionCode!! * 100 + neiroRelease
        versionName = "$versionName.$neiroRelease"
        buildConfigField("int", "NEXT_BUILD", "0")
        buildConfigField("String", "WEBGPU_VIEWER", "\"${neiro.versions.webgpuviewer.get()}\"")
        // The ways to make the reader fail, see HighQualityTest
        buildConfigField("boolean", "READER_TESTS", "false")
    }
    buildTypes {
        listOf("debug", "benchmark").forEach { name ->
            getByName(name) { buildConfigField("boolean", "READER_TESTS", "true") }
        }
        // Neiro Next: a release of its own that installs next to Neiro and updates from the next-* tags
        create("next") {
            initWith(getByName("release"))
            applicationIdSuffix = ".next"
            versionNameSuffix = "-next$neiroNext"
            buildConfigField("int", "NEXT_BUILD", "$neiroNext")
            matchingFallbacks.add("release")
        }
    }
    sourceSets {
        getByName("next").res.directories.add("src/debug/res")
    }
}

androidComponents {
    // The launcher entries, see neiro.app.LauncherIcon
    onVariants { it.sources.manifests.addStaticManifestFile("src/icons/AndroidManifest.xml") }
    // Debug builds are told the last commit's time, not the present one: else each build and test compiles all of app
    onVariants(selector().withBuildType("debug")) {
        it.buildConfigField("String", "BUILD_TIME", latestCommitTime.map { time -> "\"$time\"" })
    }
}

aboutLibraries {
    collect.configPath = file("config")
}

dependencies {
    implementation(neiro.bundles.media3)
    // Over Mihon's version of it
    implementation(neiro.webgpuviewer)
    // SQLDelight's runtime types (SqlDriver, SqlCursor) for Neiro's code in app
    implementation(libs.sqldelight.coroutines)
    implementation(projects.neiro.series)
    implementation(projects.neiro.tracking)
    testImplementation(projects.neiro.testing)
}

// The JVM that runs unit tests, the same for Neiro's modules
apply(from = "../neiro/testing/tests.gradle.kts")
val neiroSqliteLibraryPath = extra["neiroSqliteLibraryPath"] as File

// Flows through the running app (src/flows) and pictures of its screens (src/pictures), on this machine: see TESTING.md.
// Only compiled when their task is asked for by its whole name, so no other build or test pays for them; -Pneiro.flows
// and -Pneiro.pictures do it too, for the editor
val neiroAsked = gradle.startParameter.taskNames.map { it.substringAfterLast(':') }
mapOf(
    "flows" to "Runs flows through the running app",
    "pictures" to "Draws the app's screens",
).forEach { (kind, about) ->
    val name = "neiro${kind.replaceFirstChar { it.uppercase() }}"
    if (name !in neiroAsked && !providers.gradleProperty("neiro.$kind").isPresent) return@forEach
    android {
        testOptions.unitTests.isIncludeAndroidResources = true
        sourceSets.getByName("test").kotlin.directories.add("src/$kind/java")
    }
    val androidJar = configurations.maybeCreate("neiroAndroid").apply {
        isCanBeConsumed = false
        isTransitive = false
    }
    dependencies {
        androidJar(neiro.robolectric.android)
        testImplementation(neiro.robolectric)
        testImplementation(neiro.junit4)
        if (kind == "flows") testImplementation(neiro.bundles.server)
        if (kind == "flows") testImplementation(libs.androidx.webkit)
    }
    val androidJarDir = layout.buildDirectory.dir("neiro/robolectric")
    if ("neiroRobolectric" !in tasks.names) {
        tasks.register<Sync>("neiroRobolectric") {
            from(androidJar)
            into(androidJarDir)
        }
    }
    tasks.register<JavaExec>(name) {
        group = "verification"
        description = about
        dependsOn("neiroRobolectric", "neiroSqliteNatives")
        classpath = files(provider { tasks.named<Test>("testDebugUnitTest").get().classpath })
        mainClass = "neiro.$kind.Run"
        maxHeapSize = "2g"
        // For the processes it starts: the classpath is too long for a command line on Windows
        val file = layout.buildDirectory.file("neiro/$kind.args").get().asFile
        val options = listOf(
            "-Xmx1500m",
            "--enable-native-access=ALL-UNNAMED",
            "-Djava.library.path=${neiroSqliteLibraryPath.path}",
            "-Drobolectric.offline=true",
            "-Drobolectric.dependency.dir=${androidJarDir.get().asFile.path}",
            "-cp",
        )
        doFirst {
            val lines = options + classpath.asPath
            file.writeText(lines.joinToString("\n") { "\"${it.replace("\\", "\\\\")}\"" })
        }
    }
}

// Neiro's own code is held to more than Mihon's: strict/detekt.yml, and strict/baseline.txt for what was there before
val neiroStrict = configurations.create("neiroStrict") { isCanBeConsumed = false }
dependencies.add(neiroStrict.name, projects.strict)
// What `:neiro:device` has that the app and its tests don't
val neiroDevice = configurations.create("neiroDevice") {
    isCanBeConsumed = false
    // What is made for running lacks the list of Kotlin's functions
    attributes.attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_API))
}
listOf(libs.androidx.test.uiautomator, libs.androidx.test.junit, neiro.okhttp.server).forEach {
    dependencies.add(neiroDevice.name, it)
}
tasks.register<JavaExec>("strict") {
    group = "verification"
    description = "Checks Neiro's own code"
    val root = layout.settingsDirectory
    val modules = listOf(
        "app",
        "core/common",
        "data",
        "domain",
        "presentation-core",
        "neiro/device",
        "neiro/device/source",
        "neiro/series",
        "neiro/testing",
        "neiro/tracking",
    )
    val folders = modules.flatMap { module ->
        listOf("main/java", "main/kotlin", "test/java", "test/kotlin").map { root.dir("$module/src/$it/neiro").asFile }
    }
    val sources = files(folders).asFileTree.matching { include("**/*.kt") }
    val config = root.file("strict/detekt.yml").asFile
    val baseline = root.file("strict/baseline.txt").asFile
    val report = layout.buildDirectory.file("reports/strict.xml").get().asFile
    val compile = tasks.named<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>("compileDebugKotlin")
    // Without compiling the tests: only what they use
    val testCompile = tasks.named<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>("compileDebugUnitTestKotlin").get()
    val deviceLibraries = neiroDevice.incoming.artifactView {
        attributes.attribute(ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE, "android-classes-jar")
    }.files
    val analyzed = files(testCompile.libraries, compile.map { it.libraries }, deviceLibraries)
    // So GitHub sees that the checks on a phone still compile
    dependsOn(":neiro:device:compileDebugKotlin", ":neiro:device:source:compileDebugKotlin")
    val options = compile.flatMap { it.compilerOptions.optIn }
    val freeOptions = compile.flatMap { it.compilerOptions.freeCompilerArgs }
    val jvmTarget = compile.flatMap { it.compilerOptions.jvmTarget }
    inputs.files(sources, config, baseline, analyzed)
    outputs.file(report)
    classpath = neiroStrict
    mainClass = "dev.detekt.cli.Main"
    maxHeapSize = "4g"
    systemProperty("neiro.baseline", baseline.path)
    argumentProviders.add {
        listOf(
            "--input=${folders.filter { it.exists() }.joinToString(File.pathSeparator)}",
            "--base-path=${root.asFile}",
            "--config=$config",
            "--classpath=${analyzed.files.filter { it.exists() }.joinToString(File.pathSeparator)}",
            "--report=checkstyle:$report",
            "--analysis-mode=full",
            "--parallel",
            "--jvm-target=${jvmTarget.get().target}",
            "--",
            "-Xreturn-value-checker=full",
        ) + options.get().map { "-opt-in=$it" } + freeOptions.get()
    }
}

// What older Androids don't have, in Neiro's own code. Lint always runs over the whole app, so Mihon's hits are left out
// of its report here. Nothing else runs lint
val neiroLintChecks = setOf("NewApi", "Override")
android {
    lint {
        checkOnly += neiroLintChecks
        checkDependencies = true
    }
}
tasks.register("neiroLint") {
    group = "verification"
    description = "Checks Neiro's own code for what older Androids don't have"
    dependsOn("lintDebug")
    val root = layout.settingsDirectory.asFile
    val report = layout.buildDirectory.file("reports/lint-results-debug.xml")
    inputs.file(report)
    doLast {
        val issues = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(report.get().asFile).getElementsByTagName("issue")
        val own = (0..<issues.length).map { issues.item(it) as org.w3c.dom.Element }.mapNotNull { issue ->
            val at = issue.getElementsByTagName("location").item(0) as org.w3c.dom.Element
            val file = root.resolve(at.getAttribute("file")).relativeTo(root).path
            "$file:${at.getAttribute("line")} ${issue.getAttribute("id")}: ${issue.getAttribute("message")}"
                .takeIf { "neiro" in file }
        }
        if (own.isNotEmpty()) throw GradleException(own.joinToString("\n", prefix = "Not on older Androids:\n"))
    }
}
