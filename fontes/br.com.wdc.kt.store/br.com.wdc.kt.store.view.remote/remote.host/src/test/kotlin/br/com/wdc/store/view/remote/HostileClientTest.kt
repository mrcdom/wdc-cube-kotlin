package br.com.wdc.store.view.remote

import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import br.com.wdc.framework.cube.remote.RemoteProtocol
import br.com.wdc.framework.cube.remote.WebSocketConnection
import br.com.wdc.store.presentation.presenter.open.login.LoginScope
import com.google.gson.JsonParser
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking

/** What a client of the Store's remote host gets wrong is its own mistake: no alert for the user, no error in the host. */
class HostileClientTest {

    init {
        JsonOutputFactory.installCommon()
        JsonInputFactory.installCommon()
    }

    private val app = RemoteStoreApplication("hostile-client-test", TEST_SECURITY)
    private val sent = ArrayList<String>()

    @AfterTest
    fun release() = app.release()

    private fun send(request: Map<String, Any?>) = app.remote.sendResponse(request)

    @Test
    fun aPasswordThatDoesNotDecipher_isDiscarded_withNoAlert() {
        runBlocking { app.remote.safeGo("") } // no one signed in: the login
        app.remote.attach(object : WebSocketConnection {
            override fun close(code: Int, reason: String) {}
            override fun sendText(text: String) {
                sent += text
            }
        })
        val key = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        send(mapOf("requestId" to -1.0, "ping" to true, "clientKey" to Base64.getEncoder().encodeToString(key.public.encoded), "protocol" to RemoteProtocol.VERSION))
        val login = sent.flatMap { JsonParser.parseString(it).asJsonObject["scopes"]?.asJsonArray?.map { s -> s.asJsonObject["#"].asString } ?: emptyList() }
            .first { it.startsWith(LoginScope.CLASS_ID) }

        // the login's event, with a password ciphered with another key, cut short, or not ciphered at all
        send(mapOf("requestId" to 0.0, login to mapOf("p.userName" to "jdoe", "p.password" to "bm90IGNpcGhlcmVk"), "event" to listOf("$login:1")))

        assertNull(app.remote.browser.scope.alertMessage, "the client's mistake: nothing to tell the user")
        assertNotNull(app.remote.liveViews().map { it.scope }.filterIsInstance<LoginScope>().firstOrNull(), "the login stays")
        assertNull(app.subject, "and nobody signed in: the event did not run")
    }
}
