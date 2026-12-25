package br.com.wdc.store.test.schema

import br.com.wdc.store.persistence.StoreDSLContext
import br.com.wdc.store.persistence.scheme.tables.references.EN_USER
import br.com.wdc.store.scripts.sgbd.DBCreate
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.util.TestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import java.math.BigDecimal
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.jupiter.api.extension.RegisterExtension

/**
 * The seed writes into the database [DBCreate] was given, through the repositories' rules, and leaves the one the
 * module is bound to as it was.
 */
class SeedOverConnectionTest {

    companion object {
        private val env = TestEnvironment("wedocode-store-seed-over-connection")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)
    }

    @Test
    fun aDatabaseOfItsOwn_isSeeded_andTheModulesStaysAsItWas() {
        val module = StoreDSLContext.BEAN.get()
        val name = module.select(EN_USER.NAME).from(EN_USER).where(EN_USER.ID.eq(DBReset.JOHN_DOE_ID)).fetchOne(EN_USER.NAME)
        module.update(EN_USER).set(EN_USER.NAME, "Changed in the module's database").where(EN_USER.ID.eq(DBReset.JOHN_DOE_ID)).execute()
        try {
            DriverManager.getConnection("jdbc:h2:mem:seed-over-connection;DB_CLOSE_DELAY=-1", "sa", "sa").use { connection ->
                DBCreate().withConnection(connection).withReset().run()
                connection.createStatement().use { st ->
                    val users = st.executeQuery("SELECT USERNAME FROM EN_USER ORDER BY ID")
                    val logins = buildList { while (users.next()) add(users.getString(1)) }
                    assertEquals(listOf("admin", "jdoe", "jroe"), logins)

                    val paid = st.executeQuery("SELECT PRICE FROM EN_PURCHASEITEM WHERE ID = ${DBReset.ADMIN_FIRST_PURCHASE_ITEM0_ID}")
                    paid.next()
                    assertEquals(0, BigDecimal("200").compareTo(paid.getBigDecimal(1)), "the price paid back then, not the product's")
                }
                connection.createStatement().use { it.execute("DROP ALL OBJECTS") }
            }

            assertEquals(
                "Changed in the module's database",
                module.select(EN_USER.NAME).from(EN_USER).where(EN_USER.ID.eq(DBReset.JOHN_DOE_ID)).fetchOne(EN_USER.NAME),
            )
        } finally {
            module.update(EN_USER).set(EN_USER.NAME, name).where(EN_USER.ID.eq(DBReset.JOHN_DOE_ID)).execute()
        }
    }
}
