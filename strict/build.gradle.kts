// The checks of Neiro's own code, run by `./gradlew strict` (:app has the classes they need)
plugins {
    id("org.jetbrains.kotlin.jvm")
}

dependencies {
    implementation(neiro.detekt.api)
    runtimeOnly(neiro.detekt.cli)
    runtimeOnly(neiro.detekt.compose)
}
