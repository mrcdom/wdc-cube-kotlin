package br.com.wdc.store.test.repository

import br.com.wdc.framework.domain.action.ActionAnswer
import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import br.com.wdc.framework.domain.exception.BusinessException
import br.com.wdc.store.domain.product.Product
import br.com.wdc.store.domain.product.ProductCriteria
import br.com.wdc.store.domain.purchase.Purchase
import br.com.wdc.store.domain.purchaseitem.PurchaseItem
import br.com.wdc.store.domain.user.User
import br.com.wdc.store.persistence.client.HttpProductRepository
import br.com.wdc.store.persistence.client.HttpPurchaseRepository
import br.com.wdc.store.persistence.client.HttpTransport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * What the HTTP repositories make of an answer that is not the operation's: a 200 from something else on the way (a
 * proxy's page in JSON, another service, a server of another version) is a failure, not "no rows", "zero" or "not
 * written".
 */
class HttpRepositoryAnswerTest {

    init {
        JsonInputFactory.installCommon()
        JsonOutputFactory.installCommon()
    }

    /** A server that answers every POST with the same body. */
    private class Answering(private val body: String) : HttpTransport {
        override var accessTokenSupplier: (() -> String?)? = null
        override var refreshHandler: (suspend (staleToken: String) -> Boolean)? = null
        override var onAuthFailure: (() -> Unit)? = null
        override val clientId: String = "answering-client"
        override suspend fun post(path: String, body: String, public: Boolean): ActionAnswer = error("unexpected call: $path")

        override suspend fun postJson(path: String, body: String): String = this.body
        override suspend fun postJsonNullable(path: String, body: String): String? = this.body
        override suspend fun postJsonPublic(path: String, body: String): String = error("unexpected call: $path")
        override suspend fun postJsonWithAuth(path: String, body: String, token: String): String = error("unexpected call: $path")
        override suspend fun getJsonPublic(path: String): String = error("unexpected call: $path")
        override suspend fun getBytes(path: String): ByteArray? = error("unexpected call: $path")
        override suspend fun putBytes(path: String, data: ByteArray): Boolean = error("unexpected call: $path")
    }

    private fun products(answer: String) = HttpProductRepository(Answering(answer))

    private fun aProduct() = Product().apply { name = "Any"; price = 1.5 }

    @Test
    fun anAnswerWithoutTheOperationsField_isAFailure() {
        runBlocking {
            for (answer in listOf("""{}""", """{"status":"ok"}""", """{"error":"upstream"}""")) {
                val repo = products(answer)
                assertFailsWith<BusinessException>(answer) { repo.fetch(ProductCriteria()) }
                assertFailsWith<BusinessException>(answer) { repo.count(ProductCriteria()) }
                assertFailsWith<BusinessException>(answer) { repo.fetchPage(ProductCriteria(), page = 0, pageSize = 10) }
                assertFailsWith<BusinessException>(answer) { repo.insert(aProduct()) }
                assertFailsWith<BusinessException>(answer) { repo.update(aProduct().apply { id = 1L }) }
                assertFailsWith<BusinessException>(answer) { repo.delete(ProductCriteria().withProductId(1L)) }
            }
            // a page needs both: the rows and how many there are in all
            assertFailsWith<BusinessException> { products("""{"items":[]}""").fetchPage(ProductCriteria(), page = 0, pageSize = 10) }
            assertFailsWith<BusinessException> { products("""{"totalItems":3}""").fetchPage(ProductCriteria(), page = 0, pageSize = 10) }
        }
    }

    @Test
    fun aFieldOfAnotherType_isAFailure_notCoerced() {
        runBlocking {
            assertFailsWith<BusinessException> { products("""{"items":null}""").fetch(ProductCriteria()) }
            assertFailsWith<BusinessException> { products("""{"items":{"id":1}}""").fetch(ProductCriteria()) }
            assertFailsWith<BusinessException> { products("""{"count":null}""").count(ProductCriteria()) }
            assertFailsWith<BusinessException> { products("""{"count":"3"}""").count(ProductCriteria()) }
            assertFailsWith<BusinessException> { products("""{"count":true}""").delete(ProductCriteria().withProductId(1L)) }
            assertFailsWith<BusinessException> { products("""{"success":"true"}""").insert(aProduct()) }
            assertFailsWith<BusinessException> { products("""{"success":1}""").update(aProduct().apply { id = 1L }) }
            assertFailsWith<BusinessException> { products("""{"success":null}""").update(aProduct().apply { id = 1L }) }
        }
    }

    @Test
    fun theOperationsOwnAnswers_areReadAsBefore() {
        runBlocking {
            assertEquals(emptyList(), products("""{"items":[]}""").fetch(ProductCriteria()))
            assertEquals(listOf<Long?>(7L), products("""{"items":[{"id":7}],"extra":1}""").fetch(ProductCriteria()).map { it.id })
            assertEquals(3, products("""{"count":3}""").count(ProductCriteria()))
            val page = products("""{"items":[{"id":7}],"totalItems":21}""").fetchPage(ProductCriteria(), page = 1, pageSize = 10)
            assertEquals(21, page.totalItems)
            assertEquals(3, page.totalPages)
            assertFalse(products("""{"success":false}""").insert(aProduct()))
            assertFalse(products("""{"success":false}""").update(aProduct().apply { id = 1L }))

            val product = aProduct()
            assertTrue(products("""{"success":true,"id":9,"entity":{"id":9,"name":"Any","price":1.5}}""").insert(product))
            assertEquals(9L, product.id)
        }
    }

    @Test
    fun aPurchaseAnsweredWithAnotherNumberOfItems_isAFailure_notABeanLeftHalfFilled() {
        runBlocking {
            fun purchase() = Purchase().apply {
                user = User().apply { id = 2L }
                items = mutableListOf(
                    PurchaseItem().apply { product = Product().apply { id = 1L }; amount = 1 },
                    PurchaseItem().apply { product = Product().apply { id = 2L }; amount = 1 },
                )
            }
            val oneItemBack = """{"success":true,"id":5,"entity":{"id":5,"items":[{"id":50,"amount":1,"price":2.5}]}}"""
            val sent = purchase()
            assertFailsWith<BusinessException> { HttpPurchaseRepository(Answering(oneItemBack)).insert(sent) }
            assertNull(sent.items!![0].id, "no item takes the key of another")

            val bothBack = """{"success":true,"id":5,"entity":{"id":5,"items":[{"id":50,"amount":1,"price":2.5},{"id":51,"amount":1,"price":3.5}]}}"""
            val complete = purchase()
            assertTrue(HttpPurchaseRepository(Answering(bothBack)).insert(complete))
            assertEquals(listOf<Long?>(50L, 51L), complete.items!!.map { it.id })
        }
    }
}
