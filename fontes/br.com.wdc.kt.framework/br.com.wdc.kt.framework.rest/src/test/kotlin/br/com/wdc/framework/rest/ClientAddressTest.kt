package br.com.wdc.framework.rest

import br.com.wdc.framework.commons.net.TrustedProxies
import io.javalin.Javalin
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.test.Test
import kotlin.test.assertEquals

class ClientAddressTest {

    private fun addressSeen(proxies: TrustedProxies, realIp: String?): String {
        val server = Javalin.create { config ->
            ClientAddress.install(config, proxies)
            config.routes.get("/ip") { ctx -> ctx.result(ctx.ip()) }
        }.start("127.0.0.1", 0) // the address it is called on: a port taken there by another program is not given
        try {
            val request = HttpRequest.newBuilder(URI("http://127.0.0.1:${server.port()}/ip"))
                .apply { if (realIp != null) header(ClientAddress.HEADER, realIp) }
                .build()
            return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString()).body()
        } finally {
            server.stop()
        }
    }

    @Test
    fun fromATrustedProxy_theHeaderNamesTheClient() {
        assertEquals("198.51.100.7", addressSeen(TrustedProxies(listOf("127.0.0.1")), realIp = "198.51.100.7"))
        assertEquals("198.51.100.7", addressSeen(TrustedProxies(listOf("127.0.0.0/8")), realIp = "198.51.100.7"))
    }

    @Test
    fun fromAnyoneElse_theConnectionIsTheClient() {
        assertEquals("127.0.0.1", addressSeen(TrustedProxies.NONE, realIp = "198.51.100.7"))
        assertEquals("127.0.0.1", addressSeen(TrustedProxies(listOf("10.0.0.5")), realIp = "198.51.100.7"))
        assertEquals("127.0.0.1", addressSeen(TrustedProxies(listOf("127.0.0.1")), realIp = null))
    }
}
