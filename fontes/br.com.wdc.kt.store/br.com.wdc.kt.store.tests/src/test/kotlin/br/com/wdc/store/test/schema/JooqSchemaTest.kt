package br.com.wdc.store.test.schema

import br.com.wdc.store.domain.StoreTransactions
import br.com.wdc.store.persistence.StoreDSLContext
import br.com.wdc.store.persistence.scheme.sequences.SQ_USER
import br.com.wdc.store.persistence.scheme.tables.references.EN_PRODUCT
import br.com.wdc.store.persistence.scheme.tables.references.EN_PURCHASEITEM
import br.com.wdc.store.persistence.scheme.tables.references.EN_USER
import br.com.wdc.framework.codegen.GenerateJooqSchema
import br.com.wdc.store.scripts.codegen.StoreCodegen
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.util.TestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.extension.RegisterExtension

/** The versioned jOOQ classes match the schema, and the module's `DSLContext` works with them. */
class JooqSchemaTest {

    companion object {
        private val env = TestEnvironment("wedocode-store-jooq")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)
    }

    @Test
    fun versionedClasses_matchWhatTheGeneratorProducesFromDBCreate() {
        GenerateJooqSchema.render(StoreCodegen.jooqSchema()).assertFresh()
    }

    @Test
    fun dslContext_readsTheSeededDataThroughTheGeneratedTables() {
        val dsl = StoreDSLContext.BEAN.get()
        assertEquals(3, dsl.fetchCount(EN_USER))
        assertEquals("admin", dsl.select(EN_USER.USERNAME).from(EN_USER).where(EN_USER.ID.eq(DBReset.ADMIN_ID)).fetchOne()!!.value1())
        assertEquals(4, dsl.fetchCount(EN_PRODUCT))
        assertTrue(dsl.fetchCount(EN_PURCHASEITEM) > 0)
        assertNotNull(dsl.nextval(SQ_USER))
    }

    @Test
    fun generatedTables_exposeTheirPrimaryKey() {
        assertEquals(listOf("ID"), EN_USER.primaryKey.fields.map { it.name })
        assertEquals(listOf("ID"), EN_PURCHASEITEM.`as`("x1").primaryKey.fields.map { it.name })
    }

    @Test
    fun moduleTransactionService_rollsBackWritesMadeThroughTheDslContext() = runBlocking {
        val dsl = StoreDSLContext.BEAN.get()
        val tx = StoreTransactions.BEAN.get()

        assertFailsWith<IllegalStateException> {
            tx.required {
                dsl.update(EN_USER).set(EN_USER.NAME, "temporary").where(EN_USER.ID.eq(DBReset.ADMIN_ID)).execute()
                assertEquals("temporary", dsl.select(EN_USER.NAME).from(EN_USER).where(EN_USER.ID.eq(DBReset.ADMIN_ID)).fetchOne()!!.value1())
                throw IllegalStateException("desiste")
            }
        }
        assertEquals("John Smith", dsl.select(EN_USER.NAME).from(EN_USER).where(EN_USER.ID.eq(DBReset.ADMIN_ID)).fetchOne()!!.value1())

        tx.required { dsl.update(EN_USER).set(EN_USER.NAME, "definitivo").where(EN_USER.ID.eq(DBReset.ADMIN_ID)).execute() }
        assertEquals("definitivo", dsl.select(EN_USER.NAME).from(EN_USER).where(EN_USER.ID.eq(DBReset.ADMIN_ID)).fetchOne()!!.value1())
    }
}
