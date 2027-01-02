plugins {
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.compose.multiplatform) apply false
    alias(libs.plugins.compose.compiler) apply false
    alias(libs.plugins.agp) apply false
    alias(libs.plugins.android.kmp.library) apply false
    alias(libs.plugins.maven.publish) apply false
    alias(libs.plugins.dokka) apply false
    alias(libs.plugins.ksp) apply false
}

allprojects {
    group = "br.com.wdc.kt"
    version = "1.0.0"

    repositories {
        google()
        mavenCentral()
    }
}

// Kotlin/Native links run inside the Gradle daemon, and each takes a large part of its heap. With the configuration
// cache, the tasks of one project run in parallel: four framework links of one module at once ran the daemon (4 GB)
// out of memory. One link at a time, as without the cache.
abstract class NativeLinkSlot : org.gradle.api.services.BuildService<org.gradle.api.services.BuildServiceParameters.None>

val nativeLinkSlot = gradle.sharedServices.registerIfAbsent("kotlinNativeLink", NativeLinkSlot::class) {
    maxParallelUsages.set(1)
}

// The Kotlin/JS and Kotlin/Wasm npm installs (yarn, with one shared cache) ran one after the other before the
// configuration cache; run together, the Wasm one was seen to finish without writing its yarn.lock on the CI. One at
// a time, as before.
abstract class NpmInstallSlot : org.gradle.api.services.BuildService<org.gradle.api.services.BuildServiceParameters.None>

val npmInstallSlot = gradle.sharedServices.registerIfAbsent("kotlinNpmInstall", NpmInstallSlot::class) {
    maxParallelUsages.set(1)
}

tasks.withType<org.jetbrains.kotlin.gradle.targets.js.npm.tasks.KotlinNpmInstallTask>().configureEach {
    usesService(npmInstallSlot)
}

// The Kotlin/JS and Kotlin/Wasm npm projects (build/js, build/wasm) sit under this folder, whose package.json is the
// pnpm workspace's ("packageManager": "pnpm@…"). Yarn 1.22 looks up for the nearest "packageManager" and refuses to
// run under another tool's; each generated root package.json names the yarn the Kotlin plugin runs, so the search
// stops there.
plugins.withType<org.jetbrains.kotlin.gradle.targets.js.yarn.YarnPlugin> {
    val yarnVersion = extensions.getByType<org.jetbrains.kotlin.gradle.targets.js.yarn.YarnRootEnvSpec>().version
    tasks.withType<org.jetbrains.kotlin.gradle.targets.js.npm.tasks.RootPackageJsonTask>().configureEach {
        val packageJson = rootPackageJsonFile
        val packageManager = yarnVersion.map { "yarn@$it" }
        doLast {
            val file = packageJson.get().asFile
            @Suppress("UNCHECKED_CAST")
            val json = groovy.json.JsonSlurper().parse(file) as MutableMap<String, Any?>
            json["packageManager"] = packageManager.get()
            file.writeText(groovy.json.JsonOutput.prettyPrint(groovy.json.JsonOutput.toJson(json)) + "\n")
        }
    }
}

// KMP modules handle their own plugin configuration
val kmpModules = setOf("framework-commons", "framework-api", "framework-api-sample", "framework-cube", "framework-cube-test", "framework-cube-session", "framework-cube-remote-bridge", "framework-cube-remote-bridge-react", "framework-domain", "store-design", "store-i18n", "store-api", "store-domain", "store-presentation", "store-api-client", "view-compose", "view-compose-web", "view-compose-ios", "view-compose-android", "view-compose-desktop", "view-native-web", "view-native-ios", "view-native-android", "view-remote-react-kotlin")

subprojects {
    if (name !in kmpModules) {
        apply(plugin = "org.jetbrains.kotlin.jvm")

        configure<org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension> {
            jvmToolchain(21)
        }

        tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile> {
            compilerOptions {
                freeCompilerArgs.add("-opt-in=kotlin.time.ExperimentalTime")
            }
        }
    }

    tasks.withType<Test> {
        useJUnitPlatform()
        // what JUnit only warns about when it discovers the tests fails the run: a test method that returns a value
        // (`fun x() = runBlocking { assertFailsWith… }` returns the exception) is otherwise left out without a word
        systemProperty("junit.platform.discovery.issue.severity.critical", "WARNING")
    }

    tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinNativeLink>().configureEach {
        usesService(nativeLinkSlot)
    }

    // A multiplatform module that runs a symbol processor on its common code (`kspCommonMainMetadata`: the codecs of
    // the actions' structures and the JSON of the scopes', by framework-processor) generates it once, into the common source set, so every
    // target compiles the same code, the common metadata included. The generated folder is a plain path, not the KSP
    // task's output (that task reads the common sources, and would read its own output), so the tasks that read the
    // common sources wait for it by name.
    pluginManager.withPlugin("com.google.devtools.ksp") {
        pluginManager.withPlugin("org.jetbrains.kotlin.multiplatform") {
            configure<org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension> {
                sourceSets.named("commonMain") {
                    kotlin.srcDir(layout.buildDirectory.dir("generated/ksp/metadata/commonMain/kotlin"))
                }
            }
            tasks.configureEach {
                val readsCommonSources = this is org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask<*> ||
                    name.startsWith("ksp") || name.endsWith("sourcesJar", ignoreCase = true) || name.startsWith("dokka") || name.startsWith("lint")
                if (readsCommonSources && name != "kspCommonMainKotlinMetadata") dependsOn("kspCommonMainKotlinMetadata")
            }
        }
    }

    // `./gradlew test` also runs the common tests of the multiplatform modules, on the JVM. (With the old Android
    // plugin they came in through the Android unit tests; the new multiplatform plugin does not create that task.)
    pluginManager.withPlugin("org.jetbrains.kotlin.multiplatform") {
        afterEvaluate {
            if (tasks.findByName("test") == null && tasks.findByName("jvmTest") != null) {
                tasks.register("test") {
                    group = "verification"
                    description = "Runs the common tests on the JVM."
                    dependsOn("jvmTest")
                }
            }
        }
    }
}

// Framework modules published to Maven Central (artifactId = project name)
val publishedModules = mapOf(
    "framework-commons" to "Kotlin Multiplatform base utilities: serialization, logging, concurrency and coercion helpers",
    "framework-cube" to "Cube MVP: transactional navigation and presenter lifecycle for Kotlin Multiplatform",
    "framework-cube-test" to "The client of a Cube MVP application under test: off-turn calls run or held, the history it publishes, in-memory storages, a fixed clock and locale, view mocks and dialogs",
    "framework-cube-session" to "A Cube MVP application with a signed-in user: the sign-in, its resume by a persistent token, its renewal and its end, with the hooks an application uses",
    "framework-api" to "The actions' contract for Kotlin Multiplatform: REST routes, codecs without reflection, declared errors, outcomes with timing, the runner over HTTP, the sign-in's SCRAM-SHA-256, the session actions and the client's session",
    "framework-processor" to "The symbol processors (KSP) that write, from its constructor, the JSON codec of each structure of an action marked @JsonRecord and the JSON of each structure of a scope marked @ScopeStruct, for every Kotlin Multiplatform target",
    "framework-api-server" to "The server side of the actions: registry, invoker (caller, transaction, errors), the in-process runner, and the dispatcher of their HTTP requests with no web server of its own (writes carried out once, tasks, the OpenAPI document)",
    "framework-auth" to "The server side of the sign-in and the sessions: SCRAM challenges, JWT access tokens, refresh and persistent tokens, sign-in throttling, the session actions and the migration of their tables",
    "framework-domain" to "Data access contracts for Kotlin Multiplatform: repository, criteria, projection and transactions",
    "framework-persistence" to "JDBC transactions with propagation, coroutine-aware",
    "framework-jooq" to "Declarative jOOQ queries that load an object graph in one statement, for H2 and PostgreSQL",
    "framework-migration" to "Schema migrations over JDBC: each step once, in order, recorded in a log, one runner at a time",
    "framework-codegen" to "Generators of committed code: the remote views' contract, the UI texts, the design tokens, the API document and the jOOQ schema",
    "framework-rest" to "The actions over HTTP on Javalin: their routes handed to the dispatcher, CORS, the security and cache headers, Server-Timing and the client's address",
    "framework-cube-remote-backend" to "Remote Cube MVP host: presenters on the server, views in a client over the remote protocol (sessions, views, dispatch, signed history)",
    "framework-cube-remote-backend-javalin" to "The remote Cube MVP host on Javalin: the WebSocket route and the session cookies of the client page",
    "framework-cube-remote-bridge" to "Kotlin/JS client of the remote Cube MVP host, with no UI technology: session, handshake, WebSocket, scopes and events",
    "framework-cube-remote-bridge-react" to "React bindings (kotlin-wrappers) for the Kotlin/JS client of the remote Cube MVP host",
)

/** Published multiplatform modules that have no Android target: published as soon as the Kotlin plugin is applied. */
val kmpWithoutAndroid = setOf("framework-cube-remote-bridge", "framework-cube-remote-bridge-react")

/** Publishing to Maven Central, the same for every published module; only the kind of artifact changes. */
fun Project.publishToCentral(platform: com.vanniktech.maven.publish.Platform) {
    apply(plugin = "com.vanniktech.maven.publish")

    configure<com.vanniktech.maven.publish.MavenPublishBaseExtension> {
        configure(platform)

        publishToMavenCentral()

        // Maven Central requires signatures; local publishing works without a key
        if (providers.gradleProperty("signingInMemoryKey").isPresent ||
            providers.gradleProperty("signing.keyId").isPresent
        ) {
            signAllPublications()
        }

        pom {
            name.set(project.name)
            description.set(publishedModules.getValue(project.name))
            url.set("https://github.com/mrcdom/wdc-cube-kotlin")
            licenses {
                license {
                    name.set("MIT License")
                    url.set("https://opensource.org/licenses/MIT")
                }
            }
            developers {
                developer {
                    id.set("mrcdom")
                    name.set("Marcelo Domingos")
                    url.set("https://github.com/mrcdom")
                }
            }
            scm {
                url.set("https://github.com/mrcdom/wdc-cube-kotlin")
                connection.set("scm:git:https://github.com/mrcdom/wdc-cube-kotlin.git")
                developerConnection.set("scm:git:ssh://git@github.com/mrcdom/wdc-cube-kotlin.git")
            }
        }
    }
}

configure(subprojects.filter { it.name in publishedModules }) {
    // The API documentation (KDoc), published as each module's javadoc jar
    apply(plugin = "org.jetbrains.dokka")

    // The public API of each published module is kept in `api/` (a dump per platform); `check` fails when it changes
    // and the dump was not updated (`./gradlew updateKotlinAbi`), so a breaking change is never published by accident.
    pluginManager.withPlugin("org.jetbrains.kotlin.jvm") {
        configure<org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension> {
            @OptIn(org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation::class)
            abiValidation()
        }
    }
    pluginManager.withPlugin("org.jetbrains.kotlin.multiplatform") {
        configure<org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension> {
            @OptIn(org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation::class)
            abiValidation()
        }
    }

    // Maven Central namespace verified through the GitHub account; "wdc.kt" mirrors br.com.wdc.kt
    group = "io.github.mrcdom.wdc.kt"
    version = "0.6.0"

    // Multiplatform modules: they apply the Kotlin Multiplatform plugin first, then the Android library one
    pluginManager.withPlugin("com.android.kotlin.multiplatform.library") {
        publishToCentral(
            com.vanniktech.maven.publish.KotlinMultiplatform(
                javadocJar = com.vanniktech.maven.publish.JavadocJar.Dokka("dokkaGeneratePublicationHtml"),
                sourcesJar = com.vanniktech.maven.publish.SourcesJar.Sources(),
                androidVariantsToPublish = listOf("release"),
            )
        )
    }

    // Multiplatform modules without an Android target (a browser-only library)
    if (name in kmpWithoutAndroid) {
        pluginManager.withPlugin("org.jetbrains.kotlin.multiplatform") {
            publishToCentral(
                com.vanniktech.maven.publish.KotlinMultiplatform(
                    javadocJar = com.vanniktech.maven.publish.JavadocJar.Dokka("dokkaGeneratePublicationHtml"),
                    sourcesJar = com.vanniktech.maven.publish.SourcesJar.Sources(),
                )
            )
        }
    }

    // JVM-only modules
    pluginManager.withPlugin("org.jetbrains.kotlin.jvm") {
        publishToCentral(
            com.vanniktech.maven.publish.KotlinJvm(
                javadocJar = com.vanniktech.maven.publish.JavadocJar.Dokka("dokkaGeneratePublicationHtml"),
                sourcesJar = com.vanniktech.maven.publish.SourcesJar.Sources(),
            )
        )
    }
}
