// The checks on a phone, run by scripts/check-device. Self-instrumenting: they run in a process of their own, so the app
// can be replaced and killed under them, and none of its classes is there to compile with
plugins {
    alias(mihonx.plugins.android.test)
    alias(mihonx.plugins.spotless)
}

android {
    namespace = "neiro.device"

    defaultConfig {
        // As the app's
        minSdk = 29
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    targetProjectPath = ":app"
    experimentalProperties["android.experimental.self-instrumenting"] = true
}

// Not onto the phone by `installDebug`, which is for the app
tasks.configureEach { if (name.startsWith("install")) enabled = false }

dependencies {
    implementation(libs.androidx.core)
    implementation(libs.androidx.test.junit)
    implementation(libs.androidx.test.uiautomator)
    implementation(neiro.androidx.test.runner)
    implementation(neiro.okhttp.server)
}
