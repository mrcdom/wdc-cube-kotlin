package br.com.wdc.store.test.service

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.ApiError
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.ActionRunner
import br.com.wdc.framework.domain.repository.RowCap
import br.com.wdc.store.api.product.ProductListQuery
import br.com.wdc.store.api.product.ProductPriceUpdate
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
import kotlinx.coroutines.test.runTest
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

    private fun get(path: String, token: String? = null): HttpResponse<String> = HttpClient.newHttpClient().send(
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:${env.port}$path"))
            .apply { token?.let { header("Authorization", "Bearer $it") } }
            .GET().build(),
        HttpResponse.BodyHandlers.ofString(),
    )

    @Test
    fun theShoppingWorkflow_overHttp() = runTest {
        StoreServiceTestAlgorithm.testFullShoppingWorkflow(admin = env.actionsAs("admin"), other = env.actionsAs("jdoe"))
    }

    @Test
    fun aDeclaredError_arrivesAsItself() {
        val jdoe = env.actionsAs("jdoe")
        assertSame(ProductStructs.Error.NOT_FOUND, errorOf(jdoe, ProductQuery(987_654L)))
        assertSame(
            PurchaseStructs.Error.INVALID_ITEM,
            errorOf(jdoe, PurchaseCreate(Checkout("c1", listOf(PurchaseLine(DBReset.WILSON_BALL_ID, 0))))),
        )
    }

    /**
     * A checkout body whose `lines` is missing or `null` reads as no lines, and the action refuses an empty checkout:
     * what any HTTP client sees is 400 `purchase.INVALID_ITEM`, not a refusal of the body.
     */
    @Test
    fun aCheckoutWithoutLines_missingOrNull_isAnInvalidItem() {
        env.loginAs("jdoe")
        val token = env.session!!.accessToken
        fun post(body: String): HttpResponse<String> = HttpClient.newHttpClient().send(
            HttpRequest.newBuilder(URI.create("http://127.0.0.1:${env.port}/api/purchases"))
                .header("Authorization", "Bearer $token")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        val missing = post("""{"checkoutId":"no-lines-missing"}""")
        val asNull = post("""{"checkoutId":"no-lines-null","lines":null}""")
        env.logout()
        for (refused in listOf(missing, asNull)) {
            assertEquals(400, refused.statusCode(), refused.body())
            assertTrue(refused.body().contains("\"code\":\"purchase.INVALID_ITEM\""), refused.body())
        }
    }

    /** The answer of a checkout is lost and the client sends it again: over HTTP too, one purchase. */
    @Test
    fun theSameCheckoutTwice_isOnePurchase() = runTest {
        val jdoe = env.actionsAs("jdoe")
        val checkout = PurchaseCreate(Checkout("lost-answer", listOf(PurchaseLine(DBReset.WILSON_BALL_ID, 1))))
        val first = jdoe.run(checkout).purchaseId
        assertEquals(first, jdoe.run(checkout).purchaseId)
    }

    @Test
    fun theOutcome_carriesTheServersTime_andTheWholeCall() = runTest {
        val timing = env.actionsAs("jdoe").run(ProductListQuery()).timing
        assertTrue(timing.server > Duration.ZERO, "$timing: the server says its time (Server-Timing)")
        assertTrue(timing.total >= timing.server, "$timing: the whole call takes at least what the server took")
    }

    @Test
    fun withoutAToken_aRestrictedActionIsRefused() {
        val anonymous = env.anonymousActions()
        assertSame(Api.Error.SESSION_EXPIRED, errorOf(anonymous, ProductListQuery()))
        assertSame(
            Api.Error.SESSION_EXPIRED,
            errorOf(anonymous, PurchaseCreate(Checkout("c1", listOf(PurchaseLine(DBReset.WILSON_BALL_ID, 1))))),
        )
    }

    /** Only ADMIN or MANAGER change a price: over HTTP, the role comes from the session the token names. */
    @Test
    fun aPrice_isChangedByAnAdmin_andRefusedToACustomer() = runTest {
        val changed = env.actionsAs("admin").run(ProductPriceUpdate(DBReset.WILSON_BALL_ID, 49.90)).product
        assertEquals(49.90, changed.price, 1e-9)
        assertSame(Api.Error.FORBIDDEN, errorOf(env.actionsAs("jdoe"), ProductPriceUpdate(DBReset.WILSON_BALL_ID, 1.0)))
        assertSame(Api.Error.SESSION_EXPIRED, errorOf(env.anonymousActions(), ProductPriceUpdate(DBReset.WILSON_BALL_ID, 1.0)))

        // what any HTTP client sees: the route, and 403 with the error's code
        env.loginAs("jdoe")
        val refused = HttpClient.newHttpClient().send(
            HttpRequest.newBuilder(URI.create("http://127.0.0.1:${env.port}/api/products/${DBReset.WILSON_BALL_ID}/price"))
                .header("Authorization", "Bearer ${env.session!!.accessToken}")
                .header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString("""{"price":1.0}""")).build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        env.logout()
        assertEquals(403, refused.statusCode())
        assertTrue(refused.body().contains("\"code\":\"api.FORBIDDEN\""), refused.body())
        assertEquals(49.90, env.actionsAs("jdoe").run(ProductQuery(DBReset.WILSON_BALL_ID)).product.price, 1e-9)
    }

    /** A value past the bound its contract declares is refused before the action runs, with the bound in the text. */
    @Test
    fun aLimitPastItsBound_isRefused_withItsCode() {
        env.loginAs("jdoe")
        val token = env.session!!.accessToken
        val none = get("/api/products?limit=0", token)
        val tooMany = get("/api/products?limit=1001", token)
        env.logout()
        for (refused in listOf(none, tooMany)) {
            assertEquals(400, refused.statusCode(), refused.body())
            assertTrue(refused.body().contains("\"code\":\"api.INVALID_INPUT\""), refused.body())
            assertTrue(refused.body().contains("limit is at"), refused.body())
        }
    }

    /**
     * The purchases' page and page size past their bounds are refused too, not brought into them; at the server's cap
     * ([RowCap.MAX_ROWS]) a list and a page are answered.
     */
    @Test
    fun aPagePastItsBound_isRefused_andTheServersCapIsTheContracts() {
        env.loginAs("jdoe")
        val token = env.session!!.accessToken
        val refused = mapOf(
            "/api/purchases?page=0" to "page is at least 1",
            "/api/purchases?pageSize=0" to "pageSize is at least 1",
            "/api/purchases?pageSize=${RowCap.MAX_ROWS + 1}" to "pageSize is at most ${RowCap.MAX_ROWS}",
        ).mapValues { (path, detail) -> get(path, token) to detail }
        val atTheCap = listOf("/api/products?limit=${RowCap.MAX_ROWS}", "/api/purchases?page=1&pageSize=${RowCap.MAX_ROWS}")
            .associateWith { get(it, token) }
        env.logout()
        for ((path, answer) in refused) {
            val (response, detail) = answer
            assertEquals(400, response.statusCode(), "$path: ${response.body()}")
            assertTrue(response.body().contains("\"code\":\"api.INVALID_INPUT\""), response.body())
            assertTrue(response.body().contains(detail), "$path: ${response.body()}")
        }
        for ((path, response) in atTheCap) assertEquals(200, response.statusCode(), "$path: ${response.body()}")
    }

    /** What any HTTP client sees: the action's own route, and an error body with the error's code. */
    @Test
    fun eachActionHasItsRoute_andAnErrorItsCode() {
        val refused = get("/api/products/${DBReset.WILSON_BALL_ID}")
        assertEquals(401, refused.statusCode())
        assertTrue(refused.body().contains("\"code\":\"api.SESSION_EXPIRED\""), refused.body())

        env.loginAs("jdoe")
        val missing = get("/api/products/987654", env.session!!.accessToken)
        env.logout()
        assertEquals(404, missing.statusCode())
        assertTrue(missing.body().contains("\"code\":\"product.NOT_FOUND\""), missing.body())

        val spec = get("/openapi.json").body()
        // under the document's server, /api
        assertTrue(Regex("\"url\"\\s*:\\s*\"/api\"").containsMatchIn(spec), "the actions answer under /api")
        for (route in listOf("/products/{productId}", "/products/prices", "/purchases", "/purchases/{purchaseId}/receipt", "/products/{productId}/price")) {
            assertTrue(spec.contains("\"$route\""), "the API describes $route")
        }
    }
}
