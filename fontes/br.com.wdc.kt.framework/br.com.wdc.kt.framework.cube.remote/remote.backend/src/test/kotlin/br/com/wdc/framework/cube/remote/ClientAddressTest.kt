package br.com.wdc.framework.cube.remote

import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The client's address outlives its socket: an action that ends after the close still knows whom it ran for. */
class ClientAddressTest {

    init {
        JsonOutputFactory.installCommon()
        JsonInputFactory.installCommon()
    }

    private val registry = RemoteHosting(TEST_SECURITY) { _, id -> TestRemoteApplication(id) }.registry()

    private val app = registry.getOrCreate("client-address", emptyMap())

    @AfterTest
    fun release() = app.release()

    private fun connectionFrom(address: String?) = object : WebSocketConnection {
        override fun close(code: Int, reason: String) {}
        override fun sendText(text: String) {}
        override val clientIp: String? = address
    }

    @Test
    fun theAddressOfTheLastConnection_isKeptAfterItCloses() {
        assertNull(app.remote.clientAddress, "no connection yet")
        assertEquals("127.0.0.1", app.remote.clientIp)

        val first = connectionFrom("198.51.100.7")
        app.remote.attach(first)
        assertEquals("198.51.100.7", app.remote.clientAddress)
        app.remote.detach(first)
        assertEquals("198.51.100.7", app.remote.clientAddress, "after the close")

        val second = connectionFrom("203.0.113.9")
        app.remote.attach(second)
        assertEquals("203.0.113.9", app.remote.clientAddress, "a reconnection from elsewhere")
        app.remote.detach(second)
        app.remote.attach(connectionFrom(null))
        assertEquals("203.0.113.9", app.remote.clientAddress, "a connection that does not know the address")
    }
}
