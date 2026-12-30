package br.com.wdc.framework.codegen

import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

/** The classes jOOQ generates from a schema: a day and a wall-clock time bound with no zone, and no other column. */
class GenerateJooqSchemaTest {

    @Test
    fun aDateAndATimestampWithoutTimeZone_takeTheZonelessBindings(@TempDir base: Path) {
        val generated = GenerateJooqSchema.render(
            GenerateJooqSchema.Config(base)
                .withPrepare { connection ->
                    connection.createStatement().use {
                        it.execute(
                            """CREATE TABLE EN_EVENT (ID BIGINT PRIMARY KEY, HELD DATE, STARTS TIMESTAMP(6),
                               LOGGED TIMESTAMP, ANNOUNCED TIMESTAMP(6) WITH TIME ZONE, OPENS TIME(6))"""
                        )
                    }
                }
                .withTarget(Path.of("src/main/kotlin"), "br.com.wdc.sample.scheme"),
        )
        val table = generated.content("tables/EnEvent.kt")
        fun column(name: String) = table.lines().single { it.contains("val $name:") }

        assertTrue(column("HELD").endsWith("DayBinding())"), column("HELD"))
        assertTrue(column("STARTS").endsWith("WallClockBinding())"), column("STARTS"))
        assertTrue(column("LOGGED").endsWith("WallClockBinding())"), column("LOGGED"))
        for (other in listOf("ID", "ANNOUNCED", "OPENS")) {
            assertTrue("Binding" !in column(other), column(other))
        }
        assertTrue("import br.com.wdc.framework.jooq.Zoneless.WallClockBinding" in table, table)
    }
}
