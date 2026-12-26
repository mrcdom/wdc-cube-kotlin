dependencies {
    // the scopes, the events and the dialogs the remote views' contract describes
    api(project(":framework-cube"))
    // the browser's CLASS_ID, which no scope may take
    implementation(project(":framework-cube-remote-backend"))
    // the API document, written by the routes of the actions
    api(project(":framework-rest"))
    api(libs.jooq.codegen)
    implementation(libs.gson)
    implementation(libs.kotlin.reflect)

    testImplementation(libs.kotlin.test.junit5)
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.h2)
    // the texts runtime, generated for the test catalog (src/test/catalog) and committed with the tests
    testImplementation(libs.kotlinx.datetime)
    testRuntimeOnly(libs.logback.classic)
}
