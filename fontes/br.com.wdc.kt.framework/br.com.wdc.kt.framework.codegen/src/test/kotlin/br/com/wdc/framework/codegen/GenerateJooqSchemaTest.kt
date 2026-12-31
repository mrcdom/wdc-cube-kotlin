package br.com.wdc.framework.codegen

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import java.nio.file.Path
import java.util.regex.Pattern
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

/**
 * The classes jOOQ generates from a schema: a day and a wall-clock time bound with no zone, bytes bound by `setBytes`,
 * and no other column.
 */
class GenerateJooqSchemaTest {

    @Test
    fun aDateAndATimestampWithoutTimeZoneOfH2_takeTheZonelessBindings(@TempDir base: Path) {
        val table = render(base, null, "EnEvent") {
            """CREATE TABLE EN_EVENT (ID BIGINT PRIMARY KEY, HELD DATE, STARTS TIMESTAMP(6),
               LOGGED TIMESTAMP, ANNOUNCED TIMESTAMP(6) WITH TIME ZONE, OPENS TIME(6))"""
        }
        assertZoneless(table)
    }

    @Test
    fun aDateAndATimestampWithoutTimeZoneOfPostgres_takeTheZonelessBindings(@TempDir base: Path) {
        EmbeddedPostgres.builder().start().use { pg ->
            val url = pg.getJdbcUrl("postgres", "postgres")
            val table = render(base, url, "EnEvent") {
                """CREATE TABLE en_event (id BIGINT PRIMARY KEY, held DATE, starts TIMESTAMP(6),
                   logged TIMESTAMP, announced TIMESTAMP(6) WITH TIME ZONE, opens TIME(6))"""
            }
            assertZoneless(table)
        }
    }

    @Test
    fun theTypesExpressions_takeTheLongNames_asJooqReadsThem_ignoringTheirBlanks() {
        // jOOQ matches a forced type against each name of a column's type, with COMMENTS: a blank there is ignored
        fun matches(expression: String, type: String) = Pattern.compile(expression, Pattern.COMMENTS).matcher(type).matches()
        for (type in listOf("TIMESTAMP", "timestamp(6)", "timestamp without time zone", "TIMESTAMP(3) WITHOUT TIME ZONE")) {
            assertTrue(matches(GenerateJooqSchema.TIMESTAMP_TYPES, type), type)
        }
        for (type in listOf("timestamp with time zone", "TIMESTAMP(6) WITH TIME ZONE", "time")) {
            assertFalse(matches(GenerateJooqSchema.TIMESTAMP_TYPES, type), type)
        }
        assertTrue(matches(GenerateJooqSchema.DATE_TYPES, "date"))
        assertFalse(matches(GenerateJooqSchema.DATE_TYPES, "timestamp"))
        for (type in listOf("BINARY VARYING", "binary large object", "bytea", "VARBINARY(1000)")) {
            assertTrue(matches(GenerateJooqSchema.BINARY_TYPES, type), type)
        }
    }

    @Test
    fun theBinaryColumnsOfH2_takeTheBytesBinding(@TempDir base: Path) {
        val table = render(base, null, "EnFile") {
            """CREATE TABLE EN_FILE (ID BIGINT PRIMARY KEY, CONTENT VARBINARY(1000), DIGEST BINARY(32),
               PAYLOAD BINARY VARYING, ARCHIVE BLOB, NAME VARCHAR(100))"""
        }
        assertBytes(table, binary = listOf("CONTENT", "DIGEST", "PAYLOAD", "ARCHIVE"), other = listOf("ID", "NAME"))
    }

    @Test
    fun aByteaOfPostgres_takesTheBytesBinding(@TempDir base: Path) {
        EmbeddedPostgres.builder().start().use { pg ->
            val url = pg.getJdbcUrl("postgres", "postgres")
            val table = render(base, url, "EnFile") { "CREATE TABLE en_file (id BIGINT PRIMARY KEY, content BYTEA, name VARCHAR(100))" }
            assertBytes(table, binary = listOf("CONTENT"), other = listOf("ID", "NAME"))
        }
    }

    private fun render(base: Path, url: String?, table: String, ddl: () -> String): String {
        val config = GenerateJooqSchema.Config(base)
            .withPrepare { connection -> connection.createStatement().use { it.execute(ddl()) } }
            .withTarget(Path.of("src/main/kotlin"), "br.com.wdc.sample.scheme")
        if (url != null) config.withJdbc(url, "postgres", "postgres")
        return GenerateJooqSchema.render(config).content("tables/$table.kt")
    }

    private fun assertZoneless(table: String) {
        fun column(name: String) = table.lines().single { it.contains("val $name:") }
        assertTrue(column("HELD").endsWith("DayBinding())"), column("HELD"))
        assertTrue(column("STARTS").endsWith("WallClockBinding())"), column("STARTS"))
        assertTrue(column("LOGGED").endsWith("WallClockBinding())"), column("LOGGED"))
        for (other in listOf("ID", "ANNOUNCED", "OPENS")) {
            assertTrue("Binding" !in column(other), column(other))
        }
        assertTrue("import br.com.wdc.framework.jooq.Zoneless.WallClockBinding" in table, table)
    }

    private fun assertBytes(table: String, binary: List<String>, other: List<String>) {
        fun column(name: String) = table.lines().single { it.contains("val $name:") }
        for (name in binary) {
            assertTrue(column(name).contains("TableField<Record, ByteArray?>"), column(name))
            assertTrue(column(name).endsWith("BytesBinding())"), column(name))
        }
        for (name in other) {
            assertTrue("Binding" !in column(name), column(name))
        }
        assertTrue("import br.com.wdc.framework.jooq.Binary.BytesBinding" in table, table)
    }
}
