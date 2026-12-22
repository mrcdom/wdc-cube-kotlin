package br.com.wdc.store.test.service

import br.com.wdc.framework.api.server.LocalActionRunner
import br.com.wdc.store.api.impl.StoreApiImpls
import br.com.wdc.store.api.impl.StoreCaller
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.util.TestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

class StoreServiceTest {

    companion object {
        private val env = TestEnvironment()

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)
    }

    @Test
    fun test1() = runBlocking { StoreServiceTestAlgorithm.testPurchaseItemFetch(env) }

    @Test
    fun test() = runBlocking {
        StoreServiceTestAlgorithm.testFullShoppingWorkflow(admin = actionsOf(DBReset.ADMIN_ID), other = actionsOf(DBReset.JOHN_DOE_ID))
    }

    /** The actions inside the server, for [userId]: through their codecs, as over the network. */
    private fun actionsOf(userId: Long) = LocalActionRunner(StoreApiImpls.invoker, throughCodecs = true) { StoreCaller(userId, setOf("CUSTOMER")) }
}
