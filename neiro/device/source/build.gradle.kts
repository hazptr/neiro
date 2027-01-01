// The source whose series the checks on a phone read. An APK of its own: the app loads a source's classes before its own,
// so nothing the app has may be in it, Kotlin neither
plugins {
    alias(mihonx.plugins.android.application)
    alias(mihonx.plugins.spotless)
}

android {
    namespace = "neiro.device.source"

    defaultConfig {
        // As the app's
        minSdk = 29
        versionCode = 1
        versionName = "1.6.1"
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = false
    }
}

configurations.configureEach {
    if (name.endsWith("RuntimeClasspath")) exclude(group = "org.jetbrains.kotlin")
}

// Not onto the phone by `installDebug`, which is for the app
tasks.configureEach { if (name.startsWith("install")) enabled = false }

dependencies {
    compileOnly(projects.sourceApi)
    compileOnly(projects.core.common)
    compileOnly(libs.okhttp.core)
    compileOnly(libs.jsoup)
    compileOnly(libs.rxJava)
}
