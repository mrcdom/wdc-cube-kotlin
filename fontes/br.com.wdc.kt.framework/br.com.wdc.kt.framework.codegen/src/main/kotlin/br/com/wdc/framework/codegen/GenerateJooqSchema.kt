package br.com.wdc.framework.codegen

import java.nio.file.Files
import java.nio.file.Path
import java.sql.Connection
import java.sql.DriverManager
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText
import kotlin.streams.toList
import org.jooq.codegen.GenerationTool
import org.jooq.meta.jaxb.Configuration
import org.jooq.meta.jaxb.Database
import org.jooq.meta.jaxb.ForcedType
import org.jooq.meta.jaxb.Generate
import org.jooq.meta.jaxb.Generator
import org.jooq.meta.jaxb.Jdbc
import org.jooq.meta.jaxb.Target

/**
 * Generates an application's jOOQ classes, in Kotlin, from a database: H2 made in memory for the occasion, unless a
 * JDBC URL says another (PostgreSQL, say). The classes hold what the application reads: tables, columns, sequences,
 * the primary keys and the relations between tables, without records, indexes or routines. A `DATE` column and a
 * `TIMESTAMP` without time zone are bound as they are, through the types of `br.com.wdc.framework.jooq.Zoneless`, so
 * no value passes through the JVM's zone; a binary column (`VARBINARY`, `BINARY`, `BLOB`, `BYTEA`), through
 * `br.com.wdc.framework.jooq.Binary`, by `setBytes`, so H2 makes no temporary `Blob` for it.
 *
 * A [preparation][Config.withPrepare] runs on the connection first: it makes the schema in the scratch database (the
 * DDL and the migrations). The driver comes with the application.
 *
 * The classes are committed: [render] generates them in a scratch folder and answers them as the files of the
 * package's folder, so a guard test checks them with [GeneratedFiles.assertFresh] and [GeneratedFiles.write] replaces
 * them, deleting the classes of a table that went away.
 * ```
 * GenerateJooqSchema.render(GenerateJooqSchema.Config(base)
 *     .withPrepare { connection -> LibrarySchema(connection).run() }
 *     .withExcludes("EN_MIGRATION_LOG|SQ_MIGRATION_LOG")
 *     .withTarget(Path.of("library.persistence/src/main/kotlin"), "br.com.wdc.library.persistence.scheme")).write()
 * ```
 */
object GenerateJooqSchema {

    /** The database, what of it, and where the classes go, their folder from [base]. */
    class Config(base: Path) {
        val base: Path = base.toAbsolutePath().normalize()
        var url: String? = null; private set
        var user: String = "sa"; private set
        var password: String = "codegen"; private set
        var inputSchema: String? = null; private set
        var includes: String = ".*"; private set
        var excludes: String = ""; private set
        var prepare: (Connection) -> Unit = {}; private set
        var directory: Path? = null; private set
        var packageName: String? = null; private set
        var command: String = "GenerateJooqSchema"; private set

        /** The database: `jdbc:postgresql:...` or `jdbc:h2:...`; without it, an H2 made in memory. */
        fun withJdbc(url: String, user: String, password: String) = apply {
            this.url = url
            this.user = user
            this.password = password
        }

        /** The schema read: `public` on PostgreSQL, `PUBLIC` on H2, unless told another. */
        fun withInputSchema(schema: String) = apply { inputSchema = schema }

        /** The objects generated, a regular expression: all unless told otherwise. */
        fun withIncludes(regex: String) = apply { includes = regex }

        /** The objects left out, a regular expression: the migration log, say. */
        fun withExcludes(regex: String) = apply { excludes = regex }

        /** What runs on the connection first. */
        fun withPrepare(prepare: (Connection) -> Unit) = apply { this.prepare = prepare }

        /** The source folder and the package of the classes. */
        fun withTarget(directory: Path, packageName: String) = apply {
            this.directory = directory
            this.packageName = packageName
        }

        /** How to run the generator again, as the problems name it. */
        fun withCommand(command: String) = apply { this.command = command }

        internal val isPostgres: Boolean get() = url?.startsWith("jdbc:postgresql:") == true
    }

    private val counter = AtomicInteger()

    /** The type of a day. */
    internal const val DATE_TYPES = "(?i)DATE"

    /**
     * The types of a wall-clock time, with or without their digits. jOOQ reads an expression of types with `COMMENTS`,
     * so a blank in it is ignored: a blank in a name is `\s`.
     */
    internal const val TIMESTAMP_TYPES =
        "(?i)TIMESTAMP(\\s*\\(\\d+\\))?|TIMESTAMP(\\s*\\(\\d+\\))?\\s+WITHOUT\\s+TIME\\s+ZONE"

    /** The binary types, as H2 2.x and PostgreSQL name them, with or without their length; blanks as above. */
    internal const val BINARY_TYPES =
        "(?i)(BINARY|VARBINARY|BINARY\\sVARYING|LONGVARBINARY|BLOB|BINARY\\sLARGE\\sOBJECT|BYTEA)(\\s*\\(\\d+\\))?"

    /** The classes of the package, by their path from the configuration's base. */
    fun render(config: Config): GeneratedFiles {
        val directory = checkNotNull(config.directory) { "The jOOQ classes need their target" }
        val packageName = checkNotNull(config.packageName)
        val packageFolder = Path.of(packageName.replace('.', '/'))
        val scratch = Files.createTempDirectory("jooq-codegen")
        try {
            generate(config, scratch, packageName)
            val generated = scratch.resolve(packageFolder)
            val files = Files.walk(generated).use { found -> found.filter { it.isRegularFile() }.sorted().toList() }
                .associate { directory.resolve(packageFolder).resolve(generated.relativize(it)) to it.readText() }
            return GeneratedFiles(config.command, config.base, files, listOf(directory.resolve(packageFolder)))
        } finally {
            scratch.toFile().deleteRecursively()
        }
    }

    private fun generate(config: Config, outputDir: Path, packageName: String) {
        val url = config.url ?: "jdbc:h2:mem:jooq_codegen_${counter.incrementAndGet()};DB_CLOSE_DELAY=-1"
        // the connection keeps an in-memory database alive until the generation ends
        DriverManager.getConnection(url, config.user, config.password).use { connection ->
            config.prepare(connection)
            val database = Database()
                .withName(if (config.isPostgres) "org.jooq.meta.postgres.PostgresDatabase" else "org.jooq.meta.h2.H2Database")
                .withInputSchema(config.inputSchema ?: if (config.isPostgres) "public" else "PUBLIC")
                .withIncludes(config.includes)
                .withExcludes(config.excludes)
                .withIncludeForeignKeys(false)
                .withIncludeIndexes(false)
                .withIncludeRoutines(false)
                // a day and a wall-clock time bound with no zone (framework-jooq's Zoneless); a schema may have none
                .withForcedTypes(
                    ForcedType()
                        .withUserType("java.time.LocalDateTime")
                        .withBinding("br.com.wdc.framework.jooq.Zoneless.WallClockBinding")
                        .withIncludeTypes(TIMESTAMP_TYPES)
                        .withIgnoreUnused(true),
                    ForcedType()
                        .withUserType("java.time.LocalDate")
                        .withBinding("br.com.wdc.framework.jooq.Zoneless.DayBinding")
                        .withIncludeTypes(DATE_TYPES)
                        .withIgnoreUnused(true),
                    // bytes bound by setBytes (framework-jooq's Binary): jOOQ's own makes a Blob on H2's connection
                    ForcedType()
                        .withUserType("kotlin.ByteArray")
                        .withBinding("br.com.wdc.framework.jooq.Binary.BytesBinding")
                        .withIncludeTypes(BINARY_TYPES)
                        .withIgnoreUnused(true),
                )
            val generate = Generate()
                .withDeprecated(false)
                .withRecords(false)
                .withPojos(false)
                .withDaos(false)
                .withInterfaces(false)
                // the primary keys are what slices a child collection; the relations, what joins one
                .withSequences(true)
                .withKeys(true)
                .withRelations(true)
                .withIndexes(false)
                .withRoutines(false)
                .withComments(false)
                .withJavadoc(false)
                .withGeneratedAnnotation(false)
            GenerationTool.generate(
                Configuration()
                    .withJdbc(Jdbc().withUrl(url).withUser(config.user).withPassword(config.password))
                    .withGenerator(
                        Generator()
                            .withName("org.jooq.codegen.KotlinGenerator")
                            .withDatabase(database)
                            .withGenerate(generate)
                            .withTarget(Target().withPackageName(packageName).withDirectory(outputDir.toString())),
                    ),
            )
        }
    }
}
