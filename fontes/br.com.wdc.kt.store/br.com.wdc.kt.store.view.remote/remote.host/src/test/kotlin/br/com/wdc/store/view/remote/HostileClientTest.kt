package br.com.wdc.store.view.remote

import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import br.com.wdc.framework.cube.remote.RemoteBrowserPresenter
import br.com.wdc.framework.cube.remote.RemoteDispatcher
import br.com.wdc.framework.cube.remote.RemoteProtocol
import br.com.wdc.framework.cube.remote.WebSocketConnection
import br.com.wdc.store.presentation.presenter.open.login.LoginScope
import com.google.gson.Gson
import com.google.gson.JsonParser
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** What a client of the Store's remote host gets wrong is its own mistake: no alert for the user, no error in the host. */
class HostileClientTest {

    init {
        JsonOutputFactory.installCommon()
        JsonInputFactory.installCommon()
    }

    private val registry = RemoteStoreApplication.hosting(TEST_SECURITY).registry()
    private val dispatcher = RemoteDispatcher(registry)
    private val appId = TEST_SECURITY.newSessionId()
    private val sent = CopyOnWriteArrayList<String>()

    /** The page's socket, as a WebSocket route hands it to the dispatcher. */
    private val socket = object : WebSocketConnection {
        override fun close(code: Int, reason: String) {}
        override fun sendText(text: String) {
            sent += text
        }
    }

    @AfterTest
    fun release() {
        registry.get(appId)?.release()
    }

    private fun send(request: Map<String, Any?>) =
        dispatcher.received(appId.substringBefore('.'), socket, Gson().toJson(request))

    @Test
    fun aPasswordThatDoesNotDecipher_isDiscarded_withNoAlert() {
        dispatcher.connected(appId.substringBefore('.'), socket)
        val key = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        send(
            mapOf(
                "requestId" to -1.0,
                "clientKey" to Base64.getEncoder().encodeToString(key.public.encoded),
                "appId" to appId,
                "protocol" to RemoteProtocol.VERSION,
                "newPage" to true,
            ),
        )
        // the first message after the handshake makes the session; no one signed in: the login
        send(mapOf("requestId" to 0.0, "event" to listOf("${RemoteBrowserPresenter.BROWSER_VSID}:2"), "storage" to emptyMap<String, Any>()))
        val app = assertNotNull(registry.get(appId) as? RemoteStoreApplication, "the session was made")
        val login = sent.flatMap { JsonParser.parseString(it).asJsonObject["scopes"]?.asJsonArray?.map { s -> s.asJsonObject["#"].asString } ?: emptyList() }
            .first { it.startsWith(LoginScope.CLASS_ID) }

        // the login's event, with a password ciphered with another key, cut short, or not ciphered at all
        send(mapOf("requestId" to 1.0, login to mapOf("p.userName" to "jdoe", "p.password" to "bm90IGNpcGhlcmVk"), "event" to listOf("$login:1")))

        assertNull(app.remote.browser.scope.alertMessage, "the client's mistake: nothing to tell the user")
        assertNotNull(app.remote.liveViews().map { it.scope }.filterIsInstance<LoginScope>().firstOrNull(), "the login stays")
        assertNull(app.subject, "and nobody signed in: the event did not run")
    }
}
