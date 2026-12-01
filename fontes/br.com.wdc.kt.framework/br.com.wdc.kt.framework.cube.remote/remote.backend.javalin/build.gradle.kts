dependencies {
    api(project(":framework-cube-remote-backend"))
    api(libs.javalin)

    testImplementation(libs.kotlin.test.junit5)
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.logback.classic)
}
