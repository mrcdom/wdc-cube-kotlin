plugins {
    // the tests' contract (a shop's orders) is shared with the tests of the modules built on this one
    `java-test-fixtures`
    alias(libs.plugins.ksp)
}

dependencies {
    api(project(":framework-api"))
    api(project(":framework-domain"))
    // the tasks run in coroutines of their own, and a copy of a write waits for the first one
    implementation(libs.kotlinx.coroutines.core)

    // the shop's orders, the actions the tests call, are the ones the tests of framework-api call: the fixtures hold
    // the implementations of those actions
    testFixturesApi(project(":framework-api-sample"))

    // the codecs of the fixtures' structures (@JsonRecord): ItemImport, which the tests of framework-rest call too
    kspTestFixtures(project(":framework-api-processor"))

    testImplementation(libs.kotlin.test.junit5)
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.kotlinx.coroutines.test)
}

// The test fixtures are for this repository's tests only: they stay out of the published module. The sources
// variant comes when the publishing plugin asks for the sources jar, so the variants are left out after evaluation.
afterEvaluate {
    val javaComponent = components["java"] as AdhocComponentWithVariants
    configurations.filter { it.name.startsWith("testFixtures") && it.name.endsWith("Elements") }.forEach {
        javaComponent.withVariantsFromConfiguration(it) { skip() }
    }
}
