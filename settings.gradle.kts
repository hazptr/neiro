pluginManagement {
    includeBuild("gradle/build-logic")
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
        maven(url = "https://www.jitpack.io")
    }
}

dependencyResolutionManagement {
    versionCatalogs {
        create("mihonx") {
            from(files("gradle/mihon.versions.toml"))
        }
        // Neiro's own dependencies, kept out of Mihon's catalog
        create("neiro") {
            from(files("gradle/neiro.versions.toml"))
        }
    }

    @Suppress("UnstableApiUsage")
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)

    @Suppress("UnstableApiUsage")
    repositories {
        google()
        mavenCentral()
        maven(url = "https://www.jitpack.io")
        // Neiro's own builds of libraries, see its README. Nobody else is asked for them
        exclusiveContent {
            forRepository { maven(url = uri("gradle/neiro-maven")) }
            filter { includeVersion("ca.mpreg", "webgpuviewer", "61.5") }
        }
    }
}

enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

rootProject.name = "Mihon"
include(":app")
include(":baseline-profile")
include(":core-metadata")
include(":core:archive")
include(":core:common")
include(":core:metro")
include(":core:navigation")
include(":data")
include(":domain")
include(":i18n")
include(":icons:custom-material-symbols")
include(":icons:material-symbols")
include(":icons:simple-icons")
include(":neiro:device")
include(":neiro:device:source")
include(":neiro:series")
include(":neiro:testing")
include(":neiro:tracking")
include(":presentation-core")
include(":presentation-widget")
include(":source-api")
include(":source-local")
include(":strict")
include(":telemetry")
