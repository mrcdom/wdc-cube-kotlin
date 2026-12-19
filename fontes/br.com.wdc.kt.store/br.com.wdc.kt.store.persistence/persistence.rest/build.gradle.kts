dependencies {
    api(project(":store-domain"))
    api(project(":store-persistence"))
    api(project(":store-api-impl"))
    api(project(":framework-rest"))

    testImplementation(libs.kotlin.test.junit5)
    testImplementation(libs.junit.jupiter)
}
