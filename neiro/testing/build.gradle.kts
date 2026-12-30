// What unit tests share: the app's database (neiro.db.TestDatabase) and how JUnit runs them
plugins {
    alias(mihonx.plugins.android.library)
    alias(mihonx.plugins.spotless)
}

apply(from = "tests.gradle.kts")

android {
    namespace = "neiro.testing"
}

dependencies {
    api(projects.data)
    api(projects.domain)
    api(libs.bundles.test)
    api(libs.kotlinx.coroutines.test)
    api(libs.sqldelight.coroutines)

    implementation(projects.core.common)
    implementation(libs.androidx.sqlite.bundled)
    implementation(libs.sqldelight.androidxDriver)

    testImplementation(libs.kotlinx.datetime)
    testRuntimeOnly(libs.junit.platform.launcher)
}
