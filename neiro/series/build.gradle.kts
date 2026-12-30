// Neiro's rules for a series' chapters and uploads. Never needs app: what it takes of it is handed in
plugins {
    alias(mihonx.plugins.android.library)
    alias(mihonx.plugins.spotless)

    alias(libs.plugins.kotlin.serialization)
}

apply(from = "../testing/tests.gradle.kts")

android {
    namespace = "neiro.series"
}

kotlin {
    compilerOptions {
        optIn.add("kotlinx.serialization.ExperimentalSerializationApi")
    }
}

dependencies {
    api(projects.domain)
    api(projects.data)
    implementation(projects.core.common)

    implementation(libs.bundles.serialization)
    implementation(libs.bundles.sqldelight)

    compileOnly(platform(libs.androidx.compose.bom))
    compileOnly(libs.androidx.compose.runtimeAnnotation)

    testImplementation(projects.neiro.testing)
    testImplementation(libs.kotlinx.datetime)
    testRuntimeOnly(libs.junit.platform.launcher)
}
