package br.com.wdc.store.test.live

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.HttpActionRunner
import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import br.com.wdc.store.api.client.OkHttpTransport
import br.com.wdc.store.api.product.ProductListQuery
import br.com.wdc.store.api.purchase.PurchaseCreate
import br.com.wdc.store.api.purchase.PurchaseCreate.Checkout
import br.com.wdc.store.api.purchase.PurchaseCreate.PurchaseLine
import br.com.wdc.store.api.purchase.PurchasesPageQuery
import br.com.wdc.store.api.purchase.ReceiptQuery
import br.com.wdc.store.api.session.SessionQuery
import br.com.wdc.store.domain.security.CryptoProvider
import br.com.wdc.store.domain.security.JceCryptoProvider
import br.com.wdc.store.test.util.TestSession
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * End-to-end smoke test against a **running backend**, along the same path as a client over HTTP (Compose, native):
 * sign-in, catalog and image, checkout, statement and receipt — all of them the server's actions, but the image.
 *
 * Only runs with `STORE_LIVE_BACKEND_URL` in the environment (e.g. `http://localhost:8080`); without it, it is
 * skipped. The backend needs the demo seed (user `fulano`). **It writes a purchase to that backend's database.**
 */
class LiveBackendSmokeTest {

    private val baseUrl: String? = System.getenv("STORE_LIVE_BACKEND_URL")?.trim()?.trimEnd('/')?.takeIf { it.isNotEmpty() }

    @Test
    fun customer_signsIn_browses_buys_andSeesThePurchase() = runBlocking {
        assumeTrue(baseUrl != null, "set STORE_LIVE_BACKEND_URL to run against a running backend")
        JsonInputFactory.installCommon()
        JsonOutputFactory.installCommon()
        CryptoProvider.BEAN.set(JceCryptoProvider())

        val transport = OkHttpTransport(baseUrl!!)
        val session = TestSession(transport).attach()
        val actions = HttpActionRunner(transport)

        // without a session, only the session's actions answer
        assertThrows(ApiException::class.java) { runBlocking { actions.run(ProductListQuery()) } }
            .also { assertEquals(Api.Error.SESSION_EXPIRED, it.error) }

        // sign-in: the session's actions
        assertNotNull(session.signIn("fulano", "fulano"))
        assertEquals(listOf("CUSTOMER"), actions.run(SessionQuery()).user.roles)

        // catalog, and a product's image
        val catalog = actions.run(ProductListQuery()).products
        assertTrue(catalog.size >= 2, "catalog with ${catalog.size} product(s)")
        val image = HttpClient.newHttpClient().send(
            HttpRequest.newBuilder(URI("$baseUrl/image/product/${catalog.first().id}.png")).GET().build(),
            HttpResponse.BodyHandlers.ofByteArray(),
        )
        assertEquals(200, image.statusCode())
        assertEquals("image/png", image.headers().firstValue("Content-Type").orElse(""))

        // checkout, for the user the token names
        val before = actions.run(PurchasesPageQuery(0, 5)).page.totalItems
        val lines = listOf(PurchaseLine(catalog[0].id, 2), PurchaseLine(catalog[1].id, 1))
        val purchaseId = actions.run(PurchaseCreate(Checkout("smoke-" + System.nanoTime(), lines))).purchaseId

        // statement: the new purchase comes first; the receipt has its lines
        val statement = actions.run(PurchasesPageQuery(0, 5)).page
        assertEquals(before + 1, statement.totalItems)
        assertEquals(purchaseId, statement.items.first().id)
        val receipt = actions.run(ReceiptQuery(purchaseId)).receipt
        assertEquals(listOf(catalog[0].name, catalog[1].name), receipt.lines.map { it.productName })
        assertEquals(listOf(2, 1), receipt.lines.map { it.quantity })

        session.logout()
    }
}
