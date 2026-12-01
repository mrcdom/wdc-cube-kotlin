package br.com.wdc.store.view.remote

import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import br.com.wdc.framework.cube.remote.RemoteProtocol
import br.com.wdc.framework.cube.remote.WebSocketConnection
import br.com.wdc.framework.domain.exception.NotFoundException
import br.com.wdc.store.domain.product.ProductRepository
import br.com.wdc.store.presentation.presenter.open.login.LoginScope
import br.com.wdc.store.view.remote.controller.ImageController
import com.google.gson.JsonParser
import io.javalin.Javalin
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking

/** What a client of the Store's remote host gets wrong is its own mistake: no alert for the user, no error in the host. */
class HostileClientTest {

    init {
        JsonOutputFactory.installCommon()
        JsonInputFactory.installCommon()
    }

    private val app = RemoteRootPresenter("hostile-client-test")
    private val sent = ArrayList<String>()

    @AfterTest
    fun release() = app.release()

    private fun send(request: Map<String, Any?>) = app.remote.sendResponse(request)

    @Test
    fun aPasswordThatDoesNotDecipher_isDiscarded_withNoAlert() {
        runBlocking { app.remote.safeGo("") } // no one signed in: the login
        app.remote.attach(object : WebSocketConnection {
            override fun sendText(text: String) {
                sent += text
            }
        })
        val key = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        send(mapOf("requestId" to -1.0, "ping" to true, "clientKey" to Base64.getEncoder().encodeToString(key.public.encoded), "protocol" to RemoteProtocol.VERSION))
        val login = sent.flatMap { JsonParser.parseString(it).asJsonObject["scopes"]?.asJsonArray?.map { s -> s.asJsonObject["id"].asString } ?: emptyList() }
            .first { it.startsWith(LoginScope.VID) }

        // ciphered with another key, cut short, or not ciphered at all
        send(mapOf("requestId" to 0.0, login to mapOf("userName" to "fulano", "password" to "bm90IGNpcGhlcmVk")))

        assertNull(app.remote.browser.scope.alertMessage, "the client's mistake: nothing to tell the user")
        val scope = assertNotNull(app.remote.liveViews().map { it.scope }.filterIsInstance<LoginScope>().firstOrNull())
        assertNull(scope.password, "and nothing was taken for a password")
    }

    @Test
    fun theImageOfAProductThatDoesNotExist_isNotFound_andAnIdThatIsNoNumberIsABadRequest() {
        // a catalog with no such product
        val catalog = java.lang.reflect.Proxy.newProxyInstance(javaClass.classLoader, arrayOf(ProductRepository::class.java)) { _, _, _ ->
            throw NotFoundException("Product not found")
        } as ProductRepository
        ProductRepository.BEAN.set(catalog)
        val server = Javalin.create { config -> ImageController.configure(config) }.start("127.0.0.1", 0)
        try {
            fun status(path: String): Int = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI("http://127.0.0.1:${server.port()}$path")).GET().build(),
                HttpResponse.BodyHandlers.discarding(),
            ).statusCode()
            assertEquals(400, status("/image/product/not-a-number.png"))
            assertEquals(404, status("/image/product/987654.png"), "it was a 500, with an error in the host's log")
        } finally {
            ProductRepository.BEAN.set(null)
            server.stop()
        }
    }
}
