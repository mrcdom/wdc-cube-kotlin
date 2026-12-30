dependencies {
    testImplementation(project(":store-persistence"))
    testImplementation(project(":store-api-client"))
    testImplementation(project(":store-api-rest"))
    testImplementation(project(":store-scripts"))
    testImplementation(project(":store-presentation"))
    // the client of the presentation under test: StoreApplicationMock runs on its TestHost
    testImplementation(project(":framework-cube-test"))
    // the remote host, for the hostile input and fault injection properties over the remote channel
    testImplementation(project(":view-remote-host"))
    testImplementation(project(":framework-cube-remote-backend-javalin"))

    testImplementation(libs.kotlin.test.junit5)
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.logback.classic)
    testImplementation(libs.h2)
    testImplementation(libs.postgresql)
    testImplementation(libs.embedded.postgres)
    testImplementation(libs.jooq)
    testImplementation(libs.javalin)
    testImplementation(libs.gson)
    testImplementation(libs.okhttp)
    // generated cases: the hostile input and fault injection properties
    testImplementation(libs.kotest.property)
    // the structures of the view contract, made and read by ViewContractTest
    testImplementation(libs.kotlin.reflect)
}

// The same suite, on PostgreSQL. Uses an embedded PostgreSQL, which starts on its own (the first run downloads the
// binaries); with STORE_TEST_PG_URL (+ _USER, _PASSWORD) in the environment, uses that server — and deletes its data.
val testPostgres = tasks.register<Test>("testPostgres") {
    description = "Runs the test suite against PostgreSQL."
    group = "verification"
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    systemProperty("store.test.db", "postgres")
    // they check the H2 schema and the migration of old H2 databases: they do not change with the suite's database
    filter {
        excludeTestsMatching("br.com.wdc.store.test.schema.SchemaMigrationTest")
        excludeTestsMatching("br.com.wdc.store.test.schema.JooqSchemaTest")
    }
    shouldRunAfter(tasks.named("test"))
}

tasks.named("check") { dependsOn(testPostgres) }

// How many cases each property generates (hostile input, fault injection): `-PpropertyTries=2000` digs deeper.
tasks.withType<Test>().configureEach {
    providers.gradleProperty("propertyTries").orNull?.let { systemProperty("store.test.property.tries", it) }
    // the committed API document (docs/openapi.json): OpenApiSpecTest compares it with the code, and with
    // `-PacceptOpenApi` writes it again — run it so after a change to the API, and commit what changes
    inputs.files(rootDir.resolve("../docs/openapi.json")).withPropertyName("openApiDocument")
    if (providers.gradleProperty("acceptOpenApi").isPresent) systemProperty("store.test.openapi.accept", "true")
    // the committed view contract and the sources it takes its KDoc from: ViewContractTest compares them, so a
    // hand edit of a generated file, or a change only to a KDoc, runs it again
    val views = rootDir.resolve("br.com.wdc.kt.store/br.com.wdc.kt.store.view.remote/remote.views")
    inputs.files(
        fileTree(views.resolve("remote.react.typescript/src/scripts/generated/contract")),
        fileTree(views.resolve("remote.react.kotlin/src/jsMain/kotlin/br/com/wdc/store/view/remote/react/kotlin/contract")),
        fileTree(rootDir.resolve("br.com.wdc.kt.store/br.com.wdc.kt.store.presentation/src/commonMain")),
        fileTree(rootDir.resolve("br.com.wdc.kt.framework/br.com.wdc.kt.framework.cube/src/commonMain")),
    ).withPropertyName("viewContract")
}

// Mutation testing (PIT), run by mutation.sh through PIT's command line: not part of the build. These two tasks only
// write down the classpaths the script needs.
val pitest: Configuration by configurations.creating
dependencies {
    pitest("org.pitest:pitest-command-line:1.30.2")
    pitest("org.pitest:pitest-junit5-plugin:1.2.3")
    pitest("org.junit.platform:junit-platform-launcher:${libs.versions.junit.jupiter.get()}")
    // what a module's own tests need at run time and this module's do not: the Swagger UI page of framework-rest
    pitest(libs.swagger.ui)
}

tasks.register("mutationClasspath") {
    description = "Writes the test classpath and PIT's own, for mutation.sh."
    dependsOn(tasks.named("testClasses"))
    val tests = sourceSets["test"].runtimeClasspath
    val tool: FileCollection = pitest
    val testsFile = layout.buildDirectory.file("mutation/test-classpath.txt")
    val toolFile = layout.buildDirectory.file("mutation/pit-classpath.txt")
    inputs.files(tests, tool)
    outputs.files(testsFile, toolFile)
    doLast {
        testsFile.get().asFile.writeText(tests.files.joinToString("\n"))
        toolFile.get().asFile.writeText(tool.files.joinToString("\n"))
    }
}
