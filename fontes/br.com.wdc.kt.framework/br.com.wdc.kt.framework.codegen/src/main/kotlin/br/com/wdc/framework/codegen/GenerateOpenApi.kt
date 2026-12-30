package br.com.wdc.framework.codegen

import br.com.wdc.framework.api.server.OpenApiWriter
import java.nio.file.Path

/**
 * Writes the OpenAPI document of an application's actions ([OpenApiWriter], the one its server serves): the contract
 * of its API, committed, so that every change to it — an action, a field, a failure — shows in a diff and is accepted
 * on purpose. A guard test fails, with [GeneratedFiles.assertFresh], while the file does not match what the code
 * describes.
 * ```
 * val config = GenerateOpenApi.Config(base)
 *     .withDocument(OpenApiWriter(LibraryApi.ALL).apply { title = "Library API" })
 *     .withTarget(Path.of("docs/openapi.json"))
 * GenerateOpenApi.render(config).write()
 * ```
 */
object GenerateOpenApi {

    /** What the document describes and where it goes, its path from [base]. */
    class Config(base: Path) {
        val base: Path = base.toAbsolutePath().normalize()
        var document: OpenApiWriter? = null; private set
        var target: Path? = null; private set
        var command: String = "GenerateOpenApi"; private set

        /** The document: the actions' contracts, and what the application adds to them. */
        fun withDocument(document: OpenApiWriter) = apply { this.document = document }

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
    fun toJson(config: Config): String = checkNotNull(config.document) { "The API document needs the actions" }.toJson()
}
