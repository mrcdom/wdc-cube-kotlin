dependencies {
    api(project(":framework-persistence"))
    // the steps of FoldedText
    api(project(":framework-migration"))
    api(libs.jooq)
    api(libs.gson)

    testImplementation(libs.kotlin.test.junit5)
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.h2)
    testImplementation(libs.postgresql)
    testImplementation(libs.embedded.postgres)
    // PostgreSQL 18: the folded text's functions use its collation pg_unicode_fast
    testImplementation(enforcedPlatform(libs.embedded.postgres.binaries.bom))
    testRuntimeOnly(libs.logback.classic)
}
