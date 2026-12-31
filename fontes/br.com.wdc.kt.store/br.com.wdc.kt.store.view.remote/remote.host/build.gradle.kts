dependencies {
    api(project(":store-presentation"))
    api(project(":store-persistence"))
    api(project(":store-api-impl"))
    api(project(":store-scripts"))
    api(project(":framework-commons"))
    api(project(":framework-cube-remote-backend"))
    // the remote host's routes: the WebSocket and the session cookies of the client pages
    api(project(":framework-cube-remote-backend-javalin"))
    api(libs.javalin)
    api(libs.gson)
    implementation(libs.slf4j.api)
}

dependencies {
    testImplementation(libs.kotlin.test.junit5)
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.logback.classic)
}
