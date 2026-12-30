dependencies {
    api(project(":framework-api-server"))
    api(libs.kotlinx.coroutines.core)
    api(libs.javalin)

    testImplementation(testFixtures(project(":framework-api-server")))
    testImplementation(libs.kotlin.test.junit5)
    testImplementation(libs.junit.jupiter)
    // the tests read the answers' JSON with it
    testImplementation(libs.gson)
    testRuntimeOnly(libs.logback.classic)
}
