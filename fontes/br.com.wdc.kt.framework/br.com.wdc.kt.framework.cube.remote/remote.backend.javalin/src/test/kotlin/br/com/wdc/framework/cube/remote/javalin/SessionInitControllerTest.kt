package br.com.wdc.framework.cube.remote.javalin

import br.com.wdc.framework.cube.remote.RemoteApplicationRegistry
import io.javalin.Javalin
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.concurrent.CompletableFuture
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Each tab asks the host for a session id of its own: tabs that ask at the same instant get one each. */
class SessionInitControllerTest {

    private val server: Javalin = Javalin.create { config ->
        SessionInitController.configure(config, RemoteApplicationRegistry(TEST_SECURITY) { error("no session is made here") }, "ctx")
    }.start("127.0.0.1", 0)

    private val http = HttpClient.newHttpClient()

    @AfterTest
    fun stop() {
        server.stop()
    }

    private fun request(path: String = "/api/session/init") =
        HttpRequest.newBuilder(URI("http://127.0.0.1:${server.port()}$path")).build()

    private fun idOf(response: HttpResponse<String>): String {
        assertEquals(200, response.statusCode(), response.body())
        assertEquals("application/json", response.headers().firstValue("Content-Type").orElse("").substringBefore(';'))
        assertEquals("no-cache, no-store", response.headers().firstValue("Cache-Control").orElse(null))
        val id = Regex("""^\{"appId":"([^"]+)"}$""").find(response.body())?.groupValues?.get(1)
            ?: error("not an id: ${response.body()}")
        assertTrue(TEST_SECURITY.isSessionId(id), id)
        return id
    }

    @Test
    fun tabsThatAskAtTheSameInstant_getASignedIdEach() {
        val asked = List(16) { http.sendAsync(request(), HttpResponse.BodyHandlers.ofString()) }
        CompletableFuture.allOf(*asked.toTypedArray()).join()
        val ids = asked.map { idOf(it.join()) }
        assertEquals(ids.size, ids.toSet().size, "an id given twice: $ids")
    }

    @Test
    fun aPageUnderAContext_asksThere_asAtTheRoot() {
        // as in the Java framework: the route also answers under each context it is given
        idOf(http.send(request("/ctx/api/session/init"), HttpResponse.BodyHandlers.ofString()))
    }
}
