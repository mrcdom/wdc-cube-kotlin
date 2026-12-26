package br.com.wdc.store.scripts.sgbd

import br.com.wdc.framework.migration.Migration
import java.sql.Connection
import java.sql.SQLException

/**
 * `EN_PURCHASE` gets `CHECKOUT_ID`: the id a client gives a checkout, unique per user. A checkout whose answer was lost
 * and that the client sends again finds the purchase it already made, instead of making a second one. The purchases
 * made before have none: the column takes `NULL`, which the constraint does not compare.
 */
class Migration_0015_PurchaseCheckoutId(private val connection: Connection) : Migration {

    override fun steps() = listOf(
        Migration.step("step01_addTheCheckoutId") { step01_addTheCheckoutId() },
    )

    @Throws(SQLException::class)
    private fun step01_addTheCheckoutId() {
        connection.createStatement().use { stmt ->
            stmt.execute("ALTER TABLE EN_PURCHASE ADD COLUMN IF NOT EXISTS CHECKOUT_ID VARCHAR(64)")
            if (!hasTheUniqueConstraint() && !Migration_0019_ConstraintNames.hasConstraint(connection, "EN_PURCHASE", "UK_PURCHASE_CHECKOUT")) {
                stmt.execute("ALTER TABLE EN_PURCHASE ADD CONSTRAINT $UNIQUE_CONSTRAINT UNIQUE (USERID, CHECKOUT_ID)")
            }
        }
    }

    private fun hasTheUniqueConstraint(): Boolean =
        // only the current schema counts: on PostgreSQL the same database may have another one with the same tables
        connection.prepareStatement(
            """
            SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS
            WHERE UPPER(TABLE_SCHEMA) = UPPER(?) AND UPPER(TABLE_NAME) = 'EN_PURCHASE' AND UPPER(CONSTRAINT_NAME) = '$UNIQUE_CONSTRAINT'
            """.trimIndent()
        ).use { ps ->
            ps.setString(1, connection.schema)
            ps.executeQuery().use { rs -> rs.next() && rs.getInt(1) > 0 }
        }

    private companion object {
        const val UNIQUE_CONSTRAINT = "UQ_PURCHASE_CHECKOUT"
    }
}
