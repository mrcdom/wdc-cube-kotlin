dependencies {
    api(project(":store-api"))
    api(project(":framework-api-server"))
    implementation(project(":store-persistence"))
    implementation(project(":store-i18n"))

    testImplementation(libs.kotlin.test.junit5)
    testImplementation(libs.junit.jupiter)
}
