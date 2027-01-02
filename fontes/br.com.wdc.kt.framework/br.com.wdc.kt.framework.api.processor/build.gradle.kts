// The symbol processor (KSP) that writes the codec of each @JsonRecord of framework-api. It runs in the build of the
// module that declares the structures, and depends on nothing of the framework: it writes names, not types.
dependencies {
    implementation(libs.ksp.api)

    testImplementation(libs.kotlin.test.junit5)
    testImplementation(libs.junit.jupiter)
    // compiles a structure with the processor, in the test, and runs its codec
    testImplementation(libs.kctfork.ksp)
    testImplementation(project(":framework-api"))
}

// The compile testing library brings an older KSP than the build's: the tests run the one the build does
configurations.matching { it.name.startsWith("test") }.configureEach {
    resolutionStrategy.eachDependency {
        if (requested.group == "com.google.devtools.ksp") useVersion(libs.versions.ksp.get())
    }
}
