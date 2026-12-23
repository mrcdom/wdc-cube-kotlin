dependencies {
    api(project(":store-persistence"))
    // the presentation's scopes, read by GenerateViewContract
    implementation(project(":store-presentation"))
    implementation(libs.kotlin.reflect)
    // the browser's CLASS_ID, which no scope of the presentation may take
    implementation(project(":framework-cube-remote-backend"))
    implementation(libs.jooq.codegen)
    implementation(libs.h2)
    implementation(libs.logback.classic)

    testImplementation(libs.kotlin.test.junit5)
    testImplementation(libs.junit.jupiter)
}

// Regenerates the jOOQ classes of :store-persistence from the DBCreate schema.
// The result is versioned: run it after changing the DDL and commit what changes.
tasks.register<JavaExec>("generateJooqSchema") {
    group = "codegen"
    description = "Generates the jOOQ classes of :store-persistence from the DBCreate schema"
    classpath = project.the<SourceSetContainer>()["main"].runtimeClasspath
    mainClass.set("br.com.wdc.store.scripts.codegen.GenerateJooqSchema")
    args(project(":store-persistence").projectDir.resolve("src/main/kotlin").absolutePath)
}

// Writes the design tokens of tokens.json (in :store-design) as Kotlin, TypeScript and CSS.
// The result is versioned: run it after changing tokens.json and commit what changes (DesignTokensTest checks).
tasks.register<JavaExec>("generateDesignTokens") {
    group = "codegen"
    description = "Generates the design tokens (Kotlin, TypeScript, CSS) from :store-design's tokens.json"
    classpath = project.the<SourceSetContainer>()["main"].runtimeClasspath
    mainClass.set("br.com.wdc.store.scripts.codegen.GenerateDesignTokens")
    args(projectDir.parentFile.absolutePath)
}

// Writes the UI texts of catalog/<language>/ (in :store-i18n) as Kotlin and TypeScript.
// The result is versioned: run it after changing a catalog and commit what changes (MessagesCatalogTest checks).
tasks.register<JavaExec>("generateMessages") {
    group = "codegen"
    description = "Generates the UI texts (Kotlin, TypeScript) from :store-i18n's catalog/<language>/"
    classpath = project.the<SourceSetContainer>()["main"].runtimeClasspath
    mainClass.set("br.com.wdc.store.scripts.codegen.GenerateMessages")
    args(projectDir.parentFile.absolutePath)
}

// Writes the remote views' contract (TypeScript and Kotlin/JS) from the presentation's scopes.
// The result is versioned: run it after changing a scope or a structure it carries and commit what changes
// (ViewContractTest checks).
tasks.register<JavaExec>("generateViewContract") {
    group = "codegen"
    description = "Generates the remote React views' contract from the presentation's scopes"
    classpath = project.the<SourceSetContainer>()["main"].runtimeClasspath
    mainClass.set("br.com.wdc.store.scripts.codegen.GenerateViewContract")
    args(projectDir.parentFile.parentFile.absolutePath)
}
