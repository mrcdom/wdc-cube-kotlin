import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType

// The tests' contract of the actions (a shop's orders, one action per file), shared by the tests of framework-api and
// the test fixtures of framework-api-server. A module of its own, not published, so that its structures' codecs are
// generated (@JsonRecord): KSP has no run for the common tests, and what a test target generates the common tests do
// not see. It has the targets of framework-api, whose common tests use it.
plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.ksp)
}

kotlin {
    jvmToolchain(21)

    jvm()
    android {
        namespace = "br.com.wdc.framework.api.sample"
        compileSdk { version = release(37) { minorApiLevel = 1 } }
        minSdk = 26
    }
    js {
        browser()
    }
    wasmJs {
        browser()
    }
    iosArm64()
    iosSimulatorArm64()

    @OptIn(ExperimentalKotlinGradlePluginApi::class)
    applyDefaultHierarchyTemplate {
        common {
            group("jvmCommon") {
                withJvm()
                // the Android target of the com.android.kotlin.multiplatform.library plugin
                withCompilations { it.target.platformType == KotlinPlatformType.androidJvm }
            }
        }
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":framework-api"))
        }
    }
}

dependencies {
    // the codecs of the orders' structures (@JsonRecord), generated into the common code
    add("kspCommonMainMetadata", project(":framework-api-processor"))
}
