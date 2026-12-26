package br.com.wdc.store.scripts.sgbd

import br.com.wdc.framework.migration.Migration
import java.sql.Connection
import java.sql.SQLException
import org.jooq.SQLDialect

/**
 * A product's name is a plain text, compared as it is written, on both databases.
 *
 * On H2 the column was `VARCHAR_IGNORECASE`: there, `name = 'wilson ball'` found "Wilson Ball", and on PostgreSQL
 * (`TEXT`) it did not — the same request had two answers. H2's column becomes a `VARCHAR` of the same size; the rows
 * keep their names as written. A search that leaves case aside asks for it (`ILIKE`, on either database).
 *
 * Nothing to do on PostgreSQL, nor on an H2 database whose column already is a `VARCHAR`.
 */
class Migration_0013_ProductNameCaseSensitive(private val connection: Connection) : Migration {

    override fun steps() = listOf(
        Migration.step("step01_nameToVarchar") { step01_nameToVarchar() },
    )

    private val h2 = DBCreate.detectDialect(connection) == SQLDialect.H2

    @Throws(SQLException::class)
    private fun step01_nameToVarchar() {
        if (!h2 || !nameIgnoresCase()) return
        connection.createStatement().use { stmt ->
            stmt.execute("ALTER TABLE EN_PRODUCT ALTER COLUMN NAME SET DATA TYPE VARCHAR($NAME_SIZE)")
        }
    }

    private fun nameIgnoresCase(): Boolean =
        connection.prepareStatement(
            """
            SELECT DATA_TYPE FROM INFORMATION_SCHEMA.COLUMNS
            WHERE TABLE_SCHEMA = ? AND TABLE_NAME = 'EN_PRODUCT' AND COLUMN_NAME = 'NAME'
            """.trimIndent()
        ).use { ps ->
            ps.setString(1, connection.schema)
            ps.executeQuery().use { rs -> rs.next() && rs.getString(1).equals("VARCHAR_IGNORECASE", ignoreCase = true) }
        }

    private companion object {
        const val NAME_SIZE = 1_000_000
    }
}
