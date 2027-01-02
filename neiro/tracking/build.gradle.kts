// Neiro's rules and stores for tracking series. Never needs app, nor what it is made and run with: Metro, Injekt,
// WorkManager, Compose. What it takes of them is handed in
plugins {
    alias(mihonx.plugins.android.library)
    alias(mihonx.plugins.spotless)

    alias(libs.plugins.kotlin.serialization)
}

apply(from = "../testing/tests.gradle.kts")

android {
    namespace = "neiro.tracking"
}

dependencies {
    api(projects.domain)
    api(projects.data)
    implementation(projects.core.common)

    // The words for how a series stands on a list
    api(libs.moko.resources)
    implementation(libs.kotlinx.datetime)
    implementation(libs.bundles.serialization)
    implementation(libs.bundles.sqldelight)

    // Only its annotations: the screens compare these classes
    compileOnly(platform(libs.androidx.compose.bom))
    compileOnly(libs.androidx.compose.runtimeAnnotation)

    testImplementation(projects.neiro.testing)
    testRuntimeOnly(libs.junit.platform.launcher)
}
