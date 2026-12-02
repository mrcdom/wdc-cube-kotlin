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
    repositories {
        mavenCentral()
    }
    versionCatalogs {
        create("kotlinWrappers") {
            from("org.jetbrains.kotlin-wrappers:kotlin-wrappers-catalog:2026.11.1")
        }
    }
}

rootProject.name = "cube-starter"

// the modules live under src/; their Gradle names stay short
include(":shared", ":backend", ":frontend")
project(":shared").projectDir = file("src/shared")
project(":backend").projectDir = file("src/backend")
project(":frontend").projectDir = file("src/frontend")
