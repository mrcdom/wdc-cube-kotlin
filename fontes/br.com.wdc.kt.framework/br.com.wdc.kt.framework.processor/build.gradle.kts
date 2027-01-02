// The symbol processors (KSP) that write the codec of each @JsonRecord of framework-api and the JSON of each
// @ScopeStruct of framework-cube. They run in the build of the module that declares the structures, and depend on
// nothing of the framework: they write names, not types.
dependencies {
    implementation(libs.ksp.api)

    testImplementation(libs.kotlin.test.junit5)
    testImplementation(libs.junit.jupiter)
    // compiles a structure with the processor, in the test, and runs its codec
    testImplementation(libs.kctfork.ksp)
    testImplementation(project(":framework-api"))
    testImplementation(project(":framework-cube"))
}

// The compile testing library brings an older KSP than the build's: the tests run the one the build does
configurations.matching { it.name.startsWith("test") }.configureEach {
    resolutionStrategy.eachDependency {
        if (requested.group == "com.google.devtools.ksp") useVersion(libs.versions.ksp.get())
    }
}
