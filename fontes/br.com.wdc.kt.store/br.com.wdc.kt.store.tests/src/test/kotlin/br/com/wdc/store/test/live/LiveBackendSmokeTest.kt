package br.com.wdc.store.test.live

import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import br.com.wdc.framework.domain.action.HttpActionRunner
import br.com.wdc.framework.domain.action.run
import br.com.wdc.framework.domain.exception.AccessDeniedException
import br.com.wdc.framework.domain.projection.ProjectionValues
import br.com.wdc.store.domain.action.Checkout
import br.com.wdc.store.domain.action.CheckoutLine
import br.com.wdc.store.domain.action.StoreActions
import br.com.wdc.store.domain.product.Product
import br.com.wdc.store.domain.product.ProductCriteria
import br.com.wdc.store.domain.purchase.Purchase
import br.com.wdc.store.domain.purchase.PurchaseCriteria
import br.com.wdc.store.domain.purchase.PurchaseRepository
import br.com.wdc.store.domain.purchaseitem.PurchaseItem
import br.com.wdc.store.domain.purchaseitem.PurchaseItemCriteria
import br.com.wdc.store.domain.security.CryptoProvider
import br.com.wdc.store.domain.security.JceCryptoProvider
import br.com.wdc.store.domain.security.PasswordUtil
import br.com.wdc.store.domain.user.UserCriteria
import br.com.wdc.store.persistence.client.HttpProductRepository
import br.com.wdc.store.persistence.client.HttpPurchaseItemRepository
import br.com.wdc.store.persistence.client.HttpPurchaseRepository
import br.com.wdc.store.persistence.client.HttpUserRepository
import br.com.wdc.store.persistence.client.OkHttpTransport
import br.com.wdc.store.persistence.client.RestAuthClient
import br.com.wdc.store.persistence.client.RestConfig
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * End-to-end smoke test against a **running backend**, along the same path as a REST client (Compose, native):
 * login, catalog, checkout (the server's action) and statement.
 *
 * Only runs with `STORE_LIVE_BACKEND_URL` in the environment (e.g. `http://localhost:8080`); without it, it is
 * skipped. The backend must have security on and the demo seed (user `fulano`). **It writes a purchase to that
 * backend's database.**
 */
class LiveBackendSmokeTest {

    private val baseUrl: String? = System.getenv("STORE_LIVE_BACKEND_URL")?.trim()?.trimEnd('/')?.takeIf { it.isNotEmpty() }

    @Test
    fun customer_logsIn_browses_buys_andSeesThePurchase() = runBlocking {
        assumeTrue(baseUrl != null, "set STORE_LIVE_BACKEND_URL to run against a running backend")
        JsonInputFactory.installCommon()
        JsonOutputFactory.installCommon()
        CryptoProvider.BEAN.set(JceCryptoProvider())

        val transport = OkHttpTransport(baseUrl!!)
        val config = RestConfig(transport)
        val auth = RestAuthClient(config)
        config.setAuthClientInstance(auth)
        val users = HttpUserRepository(transport)
        val products = HttpProductRepository(transport)
        val purchases = HttpPurchaseRepository(transport)
        val items = HttpPurchaseItemRepository(transport)

        // login
        auth.login("fulano", "fulano")
        val me = users.fetch(UserCriteria()).single()
        assertEquals("fulano", me.userName)
        assertNull(me.password)

        // catalog
        val catalog = products.fetch(ProductCriteria().withOrderBy(ProductCriteria.OrderBy.CHEAPEST_FIRST))
        assertTrue(catalog.size >= 2, "catalog with ${catalog.size} product(s)")
        assertTrue(catalog.zipWithNext().all { (a, b) -> a.price!! <= b.price!! })
        assertNotNull(products.fetchImage(catalog.first().id!!))

        // a customer does not write to the catalog
        assertThrows(AccessDeniedException::class.java) {
            runBlocking { products.insert(Product().apply { name = "x"; price = 1.5; description = "x" }) }
        }

        // checkout: the server's action, for the user the token names
        val before = purchases.count(PurchaseCriteria())
        val purchaseId = HttpActionRunner(transport).run(
            StoreActions.checkout,
            Checkout("smoke-" + System.nanoTime(), listOf(CheckoutLine(catalog[0].id!!, 2), CheckoutLine(catalog[1].id!!, 1))),
        )
        assertNotNull(purchaseId)
        assertEquals(before + 1, purchases.count(PurchaseCriteria()))

        // statement: the new purchase comes first, with its items and products
        val pv = ProjectionValues
        val statement = purchases.fetchPage(
            PurchaseCriteria()
                .withOrderBy(PurchaseCriteria.OrderBy.MOST_RECENT_PURCHASE_FIRST)
                .withProjection(
                    Purchase().apply {
                        id = pv.i64
                        buyDate = pv.instant
                        this.items = pv.singletonList(
                            PurchaseItem().apply { id = pv.i64; amount = pv.i32; price = pv.f64; product = Product().apply { id = pv.i64; name = pv.str } },
                            PurchaseItemCriteria().withOrderBy(PurchaseItemCriteria.OrderBy.LARGEST_QUANTITY_FIRST),
                        )
                    }
                ),
            0, 5,
        )
        assertEquals(before + 1, statement.totalItems)
        val newest = statement.items.first()
        assertEquals(purchaseId, newest.id)
        assertEquals(listOf<Int?>(2, 1), newest.items!!.map { it.amount })
        assertEquals(listOf(catalog[0].name, catalog[1].name), newest.items!!.map { it.product!!.name })
        assertEquals(2, items.count(PurchaseItemCriteria().withPurchaseId(purchaseId)))

        auth.logout()
    }
}
