package br.com.wdc.framework.codegen

import br.com.wdc.framework.rest.RestApi
import java.nio.file.Path

/**
 * Writes the OpenAPI document of an application's routes ([RestApi.openApiJson], which the `openApi { }` block of
 * the routes configures): the contract of its API, committed, so that every change to it — an action, a field, a
 * failure — shows in a diff and is accepted on purpose. A guard test fails, with [GeneratedFiles.assertFresh], while
 * the file does not match what the code describes.
 * ```
 * val config = GenerateOpenApi.Config(base)
 *     .withApi(PetShopRoutes.create())
 *     .withTarget(Path.of("docs/openapi.json"))
 * GenerateOpenApi.render(config).write()
 * ```
 */
object GenerateOpenApi {

    /** What the document describes and where it goes, its path from [base]. */
    class Config(base: Path) {
        val base: Path = base.toAbsolutePath().normalize()
        var api: RestApi? = null; private set
        var target: Path? = null; private set
        var command: String = "GenerateOpenApi"; private set

        /** The routes, whose `openApi { }` block describes them. */
        fun withApi(api: RestApi) = apply { this.api = api }

        /** The document's file. */
        fun withTarget(target: Path) = apply { this.target = target }

        /** How to run the generator again, as the problems name it. */
        fun withCommand(command: String) = apply { this.command = command }
    }

    /** The document, by its path from the configuration's base. */
    fun render(config: Config): GeneratedFiles {
        val target = checkNotNull(config.target) { "The API document needs its target" }
        return GeneratedFiles(config.command, config.base, mapOf(target to toJson(config) + "\n"))
    }

    /** The document, as JSON. */
    fun toJson(config: Config): String {
        val api = checkNotNull(config.api) { "The API document needs the routes" }
        return checkNotNull(api.openApiJson) { "The routes describe no API document: configure their openApi { } block" }
    }
}
