plugins {
    alias(libs.plugins.ksp)
}

dependencies {
    // the scopes, the events and the dialogs the remote views' contract describes
    api(project(":framework-cube"))
    // the browser's CLASS_ID, which no scope may take
    implementation(project(":framework-cube-remote-backend"))
    // the API document, written from the actions' contracts
    api(project(":framework-api-server"))
    api(libs.jooq.codegen)
    implementation(libs.gson)
    implementation(libs.kotlin.reflect)

    // the JSON of the sample application's structures
    kspTest(project(":framework-api-processor"))
    testImplementation(libs.kotlin.test.junit5)
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.h2)
    // the binary columns as PostgreSQL names them
    testImplementation(libs.postgresql)
    testImplementation(libs.embedded.postgres)
    testImplementation(enforcedPlatform(libs.embedded.postgres.binaries.bom))
    // the texts runtime, generated for the test catalog (src/test/catalog) and committed with the tests
    testImplementation(libs.kotlinx.datetime)
    testRuntimeOnly(libs.logback.classic)
}
