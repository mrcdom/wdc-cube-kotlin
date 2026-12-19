package br.com.wdc.store.test.service

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.ApiError
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.ActionRunner
import br.com.wdc.store.api.product.ProductImageQuery
import br.com.wdc.store.api.product.ProductListQuery
import br.com.wdc.store.api.product.ProductQuery
import br.com.wdc.store.api.product.ProductStructs
import br.com.wdc.store.api.purchase.PurchaseCreate
import br.com.wdc.store.api.purchase.PurchaseCreate.Checkout
import br.com.wdc.store.api.purchase.PurchaseCreate.PurchaseLine
import br.com.wdc.store.api.purchase.PurchaseStructs
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.util.RestTestEnvironment
import br.com.wdc.store.test.util.TEST_JWT_SECRET
import br.com.wdc.store.test.util.TestEnvironmentExtension
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.time.Duration

/**
 * The Store's actions over HTTP, each at its own route, as a client runs them: the caller is the user the token names,
 * an error the action declares arrives as that error, and without a token only a public action is answered.
 */
class StoreActionsRestTest {

    companion object {
        private val env = RestTestEnvironment("wedocode-store-rest-actions", jwtSecret = TEST_JWT_SECRET)

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)
    }

    private fun errorOf(runner: ActionRunner, action: ApiAction<*>): ApiError =
        assertThrows(ApiException::class.java) { runBlocking { runner.run(action) } }.error

    private fun get(path: String): HttpResponse<String> = HttpClient.newHttpClient().send(
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:${env.port}$path")).GET().build(),
        HttpResponse.BodyHandlers.ofString(),
    )

    @Test
    fun theShoppingWorkflow_overHttp() = runBlocking {
        StoreServiceTestAlgorithm.testFullShoppingWorkflow(admin = env.actionsAs("admin"), other = env.actionsAs("fulano"))
    }

    @Test
    fun aDeclaredError_arrivesAsItself() {
        val fulano = env.actionsAs("fulano")
        assertSame(ProductStructs.Error.NOT_FOUND, errorOf(fulano, ProductQuery(987_654L)))
        assertSame(
            PurchaseStructs.Error.INVALID_ITEM,
            errorOf(fulano, PurchaseCreate(Checkout("c1", listOf(PurchaseLine(DBReset.WILSON_BALL_ID, 0))))),
        )
    }

    /** The answer of a checkout is lost and the client sends it again: over HTTP too, one purchase. */
    @Test
    fun theSameCheckoutTwice_isOnePurchase() = runBlocking {
        val fulano = env.actionsAs("fulano")
        val checkout = PurchaseCreate(Checkout("lost-answer", listOf(PurchaseLine(DBReset.WILSON_BALL_ID, 1))))
        val first = fulano.run(checkout).purchaseId
        assertEquals(first, fulano.run(checkout).purchaseId)
    }

    @Test
    fun theOutcome_carriesTheServersTime_andTheWholeCall() = runBlocking {
        val timing = env.actionsAs("fulano").run(ProductListQuery()).timing
        assertTrue(timing.server > Duration.ZERO, "$timing: the server says its time (Server-Timing)")
        assertTrue(timing.total >= timing.server, "$timing: the whole call takes at least what the server took")
    }

    @Test
    fun withoutAToken_onlyAPublicActionIsAnswered() {
        val anonymous = env.anonymousActions()
        assertSame(Api.Error.SESSION_EXPIRED, errorOf(anonymous, ProductListQuery()))
        assertSame(
            Api.Error.SESSION_EXPIRED,
            errorOf(anonymous, PurchaseCreate(Checkout("c1", listOf(PurchaseLine(DBReset.WILSON_BALL_ID, 1))))),
        )

        val image = runBlocking { anonymous.run(ProductImageQuery(DBReset.WILSON_BALL_ID)) }.image
        assertEquals(listOf(0x89, 'P'.code, 'N'.code, 'G'.code), image.take(4).map { it.toInt() and 0xFF }, "a PNG")
        assertSame(ProductStructs.Error.NOT_FOUND, errorOf(anonymous, ProductImageQuery(987_654L)))
    }

    /** What any HTTP client sees: the action's own route, and an error body with the error's code. */
    @Test
    fun eachActionHasItsRoute_andAnErrorItsCode() {
        val refused = get("/api/products/${DBReset.WILSON_BALL_ID}")
        assertEquals(401, refused.statusCode())
        assertTrue(refused.body().contains("\"code\":\"api.SESSION_EXPIRED\""), refused.body())

        val missing = get("/api/products/987654/image")
        assertEquals(404, missing.statusCode())
        assertTrue(missing.body().contains("\"code\":\"product.NOT_FOUND\""), missing.body())

        val spec = get("/openapi.json").body()
        for (route in listOf("/api/products/{productId}", "/api/products/prices", "/api/purchases", "/api/purchases/{purchaseId}/receipt")) {
            assertTrue(spec.contains("\"$route\""), "the API describes $route")
        }
    }
}
