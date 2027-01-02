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
            from("org.jetbrains.kotlin-wrappers:kotlin-wrappers-catalog:2026.12.1")
        }
    }
}

rootProject.name = "wdc-cube-kotlin"

// Framework modules
include(":framework-commons")
include(":framework-cube")
include(":framework-cube-test")
include(":framework-cube-session")
include(":framework-api")
include(":framework-api-server")
include(":framework-api-sample")
include(":framework-api-processor")
include(":framework-domain")
include(":framework-persistence")
include(":framework-jooq")
include(":framework-migration")
include(":framework-auth")
include(":framework-codegen")
include(":framework-rest")
include(":framework-cube-remote-backend")
include(":framework-cube-remote-backend-javalin")
include(":framework-cube-remote-bridge")
include(":framework-cube-remote-bridge-react")

// Store modules
include(":store-design")
include(":store-i18n")
include(":store-api")
include(":store-api-impl")
include(":store-api-rest")
include(":store-api-client")
include(":store-domain")
include(":store-persistence")
include(":store-scripts")
include(":store-presentation")
include(":store-tests")
include(":view-remote-host")
include(":view-remote-stress")
include(":view-remote-react-kotlin")
include(":view-compose")
include(":view-compose-web")
include(":view-compose-ios")
include(":view-compose-android")
include(":view-compose-desktop")
include(":view-native-web")
include(":view-native-ios")
include(":view-native-android")
include(":backend")

// Map module names to actual directory paths
project(":framework-commons").projectDir      = file("br.com.wdc.kt.framework/br.com.wdc.kt.framework.commons")
project(":framework-cube").projectDir         = file("br.com.wdc.kt.framework/br.com.wdc.kt.framework.cube")
project(":framework-cube-test").projectDir    = file("br.com.wdc.kt.framework/br.com.wdc.kt.framework.cube.test")
project(":framework-cube-session").projectDir = file("br.com.wdc.kt.framework/br.com.wdc.kt.framework.cube.session")
project(":framework-api").projectDir          = file("br.com.wdc.kt.framework/br.com.wdc.kt.framework.api")
project(":framework-api-server").projectDir   = file("br.com.wdc.kt.framework/br.com.wdc.kt.framework.api.server")
project(":framework-api-sample").projectDir   = file("br.com.wdc.kt.framework/br.com.wdc.kt.framework.api.sample")
project(":framework-api-processor").projectDir = file("br.com.wdc.kt.framework/br.com.wdc.kt.framework.api.processor")
project(":framework-domain").projectDir       = file("br.com.wdc.kt.framework/br.com.wdc.kt.framework.domain")
project(":framework-persistence").projectDir  = file("br.com.wdc.kt.framework/br.com.wdc.kt.framework.persistence")
project(":framework-jooq").projectDir         = file("br.com.wdc.kt.framework/br.com.wdc.kt.framework.jooq")
project(":framework-migration").projectDir    = file("br.com.wdc.kt.framework/br.com.wdc.kt.framework.migration")
project(":framework-auth").projectDir         = file("br.com.wdc.kt.framework/br.com.wdc.kt.framework.auth")
project(":framework-codegen").projectDir      = file("br.com.wdc.kt.framework/br.com.wdc.kt.framework.codegen")
project(":framework-rest").projectDir         = file("br.com.wdc.kt.framework/br.com.wdc.kt.framework.rest")
project(":framework-cube-remote-backend").projectDir          = file("br.com.wdc.kt.framework/br.com.wdc.kt.framework.cube.remote/remote.backend")
project(":framework-cube-remote-backend-javalin").projectDir  = file("br.com.wdc.kt.framework/br.com.wdc.kt.framework.cube.remote/remote.backend.javalin")
project(":framework-cube-remote-bridge").projectDir        = file("br.com.wdc.kt.framework/br.com.wdc.kt.framework.cube.remote/remote.bridge.kotlin")
project(":framework-cube-remote-bridge-react").projectDir  = file("br.com.wdc.kt.framework/br.com.wdc.kt.framework.cube.remote/remote.bridge.kotlin.react")
project(":store-design").projectDir        = file("br.com.wdc.kt.store/br.com.wdc.kt.store.design")
project(":store-i18n").projectDir          = file("br.com.wdc.kt.store/br.com.wdc.kt.store.i18n")
project(":store-api").projectDir = file("br.com.wdc.kt.store/br.com.wdc.kt.store.api")
project(":store-api-impl").projectDir = file("br.com.wdc.kt.store/br.com.wdc.kt.store.api.impl")
project(":store-api-rest").projectDir = file("br.com.wdc.kt.store/br.com.wdc.kt.store.api.rest")
project(":store-api-client").projectDir = file("br.com.wdc.kt.store/br.com.wdc.kt.store.api.client")
project(":store-domain").projectDir        = file("br.com.wdc.kt.store/br.com.wdc.kt.store.domain")
project(":store-persistence").projectDir   = file("br.com.wdc.kt.store/br.com.wdc.kt.store.persistence/persistence.impl")
project(":store-scripts").projectDir       = file("br.com.wdc.kt.store/br.com.wdc.kt.store.scripts")
project(":store-presentation").projectDir  = file("br.com.wdc.kt.store/br.com.wdc.kt.store.presentation")
project(":store-tests").projectDir         = file("br.com.wdc.kt.store/br.com.wdc.kt.store.tests")
project(":view-remote-host").projectDir = file("br.com.wdc.kt.store/br.com.wdc.kt.store.view.remote/remote.host")
project(":view-remote-stress").projectDir = file("br.com.wdc.kt.store/br.com.wdc.kt.store.view.remote/remote.stress")
project(":view-remote-react-kotlin").projectDir = file("br.com.wdc.kt.store/br.com.wdc.kt.store.view.remote/remote.views/remote.react.kotlin")
project(":view-compose").projectDir             = file("br.com.wdc.kt.store/br.com.wdc.kt.store.view.compose")
project(":view-compose-web").projectDir        = file("br.com.wdc.kt.store/br.com.wdc.kt.store.view.compose/compose.web")
project(":view-compose-ios").projectDir        = file("br.com.wdc.kt.store/br.com.wdc.kt.store.view.compose/compose.ios")
project(":view-compose-android").projectDir    = file("br.com.wdc.kt.store/br.com.wdc.kt.store.view.compose/compose.android")
project(":view-compose-desktop").projectDir    = file("br.com.wdc.kt.store/br.com.wdc.kt.store.view.compose/compose.desktop")
project(":view-native-web").projectDir         = file("br.com.wdc.kt.store/br.com.wdc.kt.store.view.native/native.web")
project(":view-native-ios").projectDir         = file("br.com.wdc.kt.store/br.com.wdc.kt.store.view.native/native.ios")
project(":view-native-android").projectDir     = file("br.com.wdc.kt.store/br.com.wdc.kt.store.view.native/native.android")
project(":backend").projectDir                = file("br.com.wdc.kt.store/br.com.wdc.kt.store.backend")
