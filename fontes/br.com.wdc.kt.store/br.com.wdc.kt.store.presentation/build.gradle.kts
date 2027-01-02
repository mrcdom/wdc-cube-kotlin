plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.ksp)
}

kotlin {
    jvmToolchain(21)
    jvm()
    android {
        namespace = "br.com.wdc.store.presentation"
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

    sourceSets.all {
        languageSettings.optIn("kotlin.time.ExperimentalTime")
    }

    sourceSets {
        getByName("commonMain") {
            dependencies {
                api(project(":store-domain"))
                api(project(":store-api"))
                api(project(":framework-cube"))
                api(project(":framework-cube-session"))
                // the keys of the UI texts; the views translate them
                api(project(":store-i18n"))
            }
        }
    }
}

dependencies {
    // writes the JSON of each @ScopeStruct, once, for every target (the root build wires the generated folder)
    add("kspCommonMainMetadata", project(":framework-api-processor"))
}
