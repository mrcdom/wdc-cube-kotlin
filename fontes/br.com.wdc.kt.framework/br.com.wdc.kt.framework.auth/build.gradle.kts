dependencies {
    api(project(":framework-api-server"))
    api(project(":framework-persistence"))
    api(project(":framework-migration"))
    // the columns' types: a wall-clock time bound with no zone (Zoneless)
    api(project(":framework-jooq"))
    api(libs.jooq)
    implementation(libs.gson)

    testImplementation(libs.kotlin.test.junit5)
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.h2)
    testRuntimeOnly(libs.logback.classic)
}
