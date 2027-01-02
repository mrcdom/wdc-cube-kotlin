plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.ksp)
}

/** The framework as an application names it: its version is the one just published. */
val framework = providers.gradleProperty("framework").get()

fun framework(module: String) = "io.github.mrcdom.wdc.kt:framework-$module:$framework"

kotlin {
    jvmToolchain(21)
}

dependencies {
    // every published module a JVM server takes
    implementation(framework("api"))
    implementation(framework("api-server"))
    implementation(framework("auth"))
    implementation(framework("codegen"))
    implementation(framework("commons"))
    implementation(framework("cube"))
    implementation(framework("cube-remote-backend"))
    implementation(framework("cube-remote-backend-javalin"))
    implementation(framework("cube-session"))
    implementation(framework("domain"))
    implementation(framework("jooq"))
    implementation(framework("migration"))
    implementation(framework("persistence"))
    implementation(framework("rest"))
    ksp(framework("api-processor"))

    testImplementation(framework("cube-test"))
    testImplementation(libs.kotlin.test.junit5)
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
}
