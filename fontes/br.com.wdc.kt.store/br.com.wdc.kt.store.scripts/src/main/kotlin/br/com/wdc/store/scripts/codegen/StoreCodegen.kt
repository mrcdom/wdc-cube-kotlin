package br.com.wdc.store.scripts.codegen

import br.com.wdc.framework.api.server.OpenApiWriter
import br.com.wdc.framework.codegen.GenerateDesignTokens
import br.com.wdc.framework.codegen.GenerateJooqSchema
import br.com.wdc.framework.codegen.GenerateMessages
import br.com.wdc.framework.codegen.GenerateOpenApi
import br.com.wdc.framework.codegen.GenerateViewContract
import br.com.wdc.store.presentation.StoreApplication
import br.com.wdc.store.presentation.i18n.Message
import br.com.wdc.store.scripts.sgbd.DBCreate
import java.nio.file.Files
import java.nio.file.Path

/**
 * The WDC Store's configuration of the framework's generators (`:framework-codegen`), every path from `fontes/`:
 *
 * - [viewContract]: the remote views' contract, for the React clients in TypeScript and in Kotlin/JS;
 * - [messages]: the UI texts of `:store-i18n`'s `catalog/<language>/`, for Kotlin (with the presentation's factories)
 *   and the TypeScript client;
 * - [tokens]: the design tokens of `:store-design`'s `tokens.json`, for Kotlin, the TypeScript client and the
 *   landing page's CSS;
 * - [openApi]: `docs/openapi.json`, from the actions' contracts and the image route;
 * - [jooqSchema]: the jOOQ classes of `:store-persistence`, from the schema [DBCreate] makes in an H2 in memory.
 *
 * The generated files are committed, and the guard tests fail while one is stale. From `fontes/`, one Gradle task
 * each: `./gradlew :store-scripts:generateViewContract` (`generateMessages`, `generateDesignTokens`,
 * `generateJooqSchema`); the API document is written by its test, with `-PacceptOpenApi`, since the routes need the
 * Store's services.
 */
object StoreCodegen {

    private const val STORE = "br.com.wdc.kt.store"

    private const val VIEWS = "$STORE/br.com.wdc.kt.store.view.remote/remote.views"

    private const val TS_CLIENT = "$VIEWS/remote.react.typescript/src/scripts"

    /** Runs the generator named (`contract`, `messages`, `tokens`, `jooq`), and prints what it did. */
    @JvmStatic
    fun main(args: Array<String>) {
        val fontes = args.getOrNull(1)?.let(Path::of) ?: fontes()
        val written = when (val name = args.firstOrNull()) {
            "contract" -> GenerateViewContract.render(viewContract(fontes)).write()
            "messages" -> GenerateMessages.render(messages(fontes)).write()
            "tokens" -> GenerateDesignTokens.render(tokens(fontes)).write()
            "jooq" -> GenerateJooqSchema.render(jooqSchema(fontes)).write()
            else -> error("Name the generator: contract, messages, tokens or jooq (was $name)")
        }
        println("${args.first()}: $written")
    }

    /** `fontes/`, found from the working directory: the build's, or a module's under it. */
    fun fontes(): Path {
        val here = Path.of("").toAbsolutePath().normalize()
        return generateSequence(here) { it.parent }
            .firstOrNull { Files.isDirectory(it.resolve("br.com.wdc.kt.framework")) && Files.isDirectory(it.resolve(STORE)) }
            ?: error("fontes/ is not above $here")
    }

    /** The remote views' contract of the presentation's scopes. */
    fun viewContract(fontes: Path = fontes()): GenerateViewContract.Config = GenerateViewContract.Config(fontes)
        .withApplication(StoreApplication::class)
        .withMessageType(Message::class)
        .withSources(
            Path.of("$STORE/br.com.wdc.kt.store.presentation/src/commonMain/kotlin"),
            Path.of("br.com.wdc.kt.framework/br.com.wdc.kt.framework.cube/src/commonMain/kotlin"),
        )
        .withTypeScript(Path.of("$TS_CLIENT/generated/contract"))
        .withKotlin(Path.of("$VIEWS/remote.react.kotlin/src/jsMain/kotlin"), "br.com.wdc.store.view.remote.react.kotlin.contract")
        .withCommand("./gradlew :store-scripts:generateViewContract")

    /** The UI texts, from the catalog of `:store-i18n`. */
    fun messages(fontes: Path = fontes()): GenerateMessages.Config = GenerateMessages.Config(fontes)
        .withCatalog(Path.of("$STORE/br.com.wdc.kt.store.i18n/catalog"))
        .withCatalogLabel("br.com.wdc.kt.store.i18n/catalog/<language>/*.json")
        .withPrefix("Store")
        .withKotlin(Path.of("$STORE/br.com.wdc.kt.store.i18n/src/commonMain/kotlin/br/com/wdc/store/i18n"), "br.com.wdc.store.i18n")
        .withKotlinFactories(
            Path.of("$STORE/br.com.wdc.kt.store.presentation/src/commonMain/kotlin/br/com/wdc/store/presentation/i18n"),
            "br.com.wdc.store.presentation.i18n",
        )
        .withTypeScript(Path.of("$TS_CLIENT/messages.ts"))
        .withCommand("./gradlew :store-scripts:generateMessages")

    /** The design tokens, from `:store-design`'s `tokens.json`. */
    fun tokens(fontes: Path = fontes()): GenerateDesignTokens.Config = GenerateDesignTokens.Config(fontes)
        .withSource(Path.of("$STORE/br.com.wdc.kt.store.design/tokens.json"))
        .withSourceLabel("br.com.wdc.kt.store.design/tokens.json")
        .withPrefix("store")
        .withObjectName("StoreTokens")
        .withTitle("The WDC Store's design tokens")
        .withKotlin(Path.of("$STORE/br.com.wdc.kt.store.design/src/commonMain/kotlin/br/com/wdc/store/design"), "br.com.wdc.store.design")
        .withTypeScript(Path.of("$TS_CLIENT/tokens.ts"))
        .withCss(Path.of("$STORE/br.com.wdc.kt.store.backend/src/main/resources/landing/tokens.css"))
        .withCommand("./gradlew :store-scripts:generateDesignTokens")

    /** The API document of [document], the Store's actions and image route (`StoreApiRoutes.openApi()`). */
    fun openApi(document: OpenApiWriter, fontes: Path = fontes()): GenerateOpenApi.Config = GenerateOpenApi.Config(fontes)
        .withDocument(document)
        .withTarget(Path.of("../docs/openapi.json"))
        .withCommand("./gradlew :store-tests:test --tests \"*OpenApiSpecTest*\" -PacceptOpenApi")

    /** The jOOQ classes of `:store-persistence`, from the schema [DBCreate] makes, with the migrations. */
    fun jooqSchema(fontes: Path = fontes()): GenerateJooqSchema.Config = GenerateJooqSchema.Config(fontes)
        .withPrepare { connection -> DBCreate().withConnection(connection).withSkipReset().run() }
        // the migration log is the scripts' business; TO_BASE64 is the JSON dialect's function
        .withExcludes("EN_MIGRATION_LOG|SQ_MIGRATION_LOG|TO_BASE64")
        .withTarget(Path.of("$STORE/br.com.wdc.kt.store.persistence/persistence.impl/src/main/kotlin"), "br.com.wdc.store.persistence.scheme")
        .withCommand("./gradlew :store-scripts:generateJooqSchema")
}
