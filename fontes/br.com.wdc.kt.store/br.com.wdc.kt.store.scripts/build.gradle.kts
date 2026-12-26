dependencies {
    api(project(":store-persistence"))
    api(project(":framework-migration"))
    // the generators; the Store only configures them (StoreCodegen)
    api(project(":framework-codegen"))
    // the presentation's scopes, read by the view contract
    implementation(project(":store-presentation"))
    implementation(libs.h2)
    implementation(libs.logback.classic)

    testImplementation(libs.kotlin.test.junit5)
    testImplementation(libs.junit.jupiter)
}

// Each task runs one of the framework's generators as StoreCodegen configures it, from fontes/. The results are
// committed: run the task after changing what it reads, and commit what changes (the guard tests fail until then).
fun generator(name: String, generator: String, what: String) = tasks.register<JavaExec>(name) {
    group = "codegen"
    description = what
    classpath = project.the<SourceSetContainer>()["main"].runtimeClasspath
    mainClass.set("br.com.wdc.store.scripts.codegen.StoreCodegen")
    args(generator, rootDir.absolutePath)
}

generator("generateJooqSchema", "jooq", "Generates the jOOQ classes of :store-persistence from the DBCreate schema")
generator("generateDesignTokens", "tokens", "Generates the design tokens (Kotlin, TypeScript, CSS) from :store-design's tokens.json")
generator("generateMessages", "messages", "Generates the UI texts (Kotlin, TypeScript) from :store-i18n's catalog/<language>/")
generator("generateViewContract", "contract", "Generates the remote React views' contract from the presentation's scopes")
