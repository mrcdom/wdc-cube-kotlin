package br.com.wdc.store.scripts.sgbd

import br.com.wdc.framework.migration.Migration
import java.sql.Connection
import java.sql.SQLException

/**
 * An index on each foreign key, in the databases created before [DBCreate] made them.
 *
 * PostgreSQL does not index a foreign key on its own (H2 does): without it, every purchase read with its items scanned
 * the whole table of items, and ending a user's sessions scanned all the sessions. The user's intent secret needs none:
 * its key is the user.
 */
class Migration_0014_ForeignKeyIndexes(private val connection: Connection) : Migration {

    override fun steps() = listOf(
        Migration.step("step01_indexForeignKeys") { step01_indexForeignKeys() },
    )

    @Throws(SQLException::class)
    private fun step01_indexForeignKeys() {
        connection.createStatement().use { stmt ->
            for (index in FOREIGN_KEY_INDEXES) {
                stmt.execute("CREATE INDEX IF NOT EXISTS $index")
            }
        }
    }

    private companion object {
        val FOREIGN_KEY_INDEXES = listOf(
            "IX_PURCHASE_USER ON EN_PURCHASE (USERID)",
            "IX_PURCHASEITEM_PURCHASE ON EN_PURCHASEITEM (PURCHASEID)",
            "IX_PURCHASEITEM_PRODUCT ON EN_PURCHASEITEM (PRODUCTID)",
            "IX_USER_SESSION_USER ON EN_USER_SESSION (USERID)",
        )
    }
}
