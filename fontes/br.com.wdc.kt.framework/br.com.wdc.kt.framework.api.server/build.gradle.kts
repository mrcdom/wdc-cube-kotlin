dependencies {
    api(project(":framework-api"))
    api(project(":framework-domain"))

    testImplementation(libs.kotlin.test.junit5)
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.kotlinx.coroutines.test)
}
