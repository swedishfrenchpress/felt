pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "felt"
include(":app")
include(":macrobenchmark")

// The engine of the quantum vault: a Kotlin library with a Gradle build of
// its own, so it also builds and tests without the app (vaultkit/README.md).
includeBuild("vaultkit")
