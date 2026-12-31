package br.com.wdc.store.backend

import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import br.com.wdc.store.domain.StoreConfig
import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The whole backend, whose API answers every path under `/api` that no action has, at the root and under each deployed
 * context: the remote host's own route under it, where a remote page asks for its session id, is still the remote
 * host's, in both places. The fallback comes last: an unknown path inside a context goes to the context's page.
 */
class RouteOrderTest {

    private lateinit var workDir: Path
    private lateinit var server: BackendServer
    private var port = 0

    @BeforeTest
    fun setUp() {
        JsonOutputFactory.installCommon()
        JsonInputFactory.installCommon()
        workDir = Files.createTempDirectory("route-order")
        val config = Files.createDirectories(workDir.resolve("config"))
        Files.writeString(
            config.resolve("application.toml"),
            """
            [database]
            url = "jdbc:h2:mem:route-order;DB_CLOSE_DELAY=-1"

            [security]
            jwt.secret = "route-order-test-secret-of-forty-bytes-long"
            """.trimIndent(),
        )
        // a deployed remote client, so the API answers under its context as well
        val context = Files.createDirectories(workDir.resolve("deployment").resolve("remote.react.kotlin"))
        Files.writeString(context.resolve("index.html"), "<!doctype html><title>remote</title>")
        port = ServerSocket(0).use { it.localPort }
        StoreConfig.Internals.load(workDir)
        server = BackendServer(port)
        server.start()
    }

    @AfterTest
    fun tearDown() {
        if (::server.isInitialized) server.stop()
        workDir.toFile().deleteRecursively()
    }

    private fun get(http: HttpClient, path: String): HttpResponse<String> = http.send(
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path")).GET().build(),
        HttpResponse.BodyHandlers.ofString(),
    )

    @Test
    fun aRemotePage_getsItsSessionId_andAPathNoActionHas_isTheApisToRefuse() {
        HttpClient.newHttpClient().use { http ->
            for (prefix in listOf("", "/remote.react.kotlin")) {
                val init = get(http, "$prefix/api/session/init")
                assertEquals(200, init.statusCode(), "$prefix: ${init.body()}")
                assertTrue(init.body().startsWith("{\"appId\":\""), "$prefix: ${init.body()}")

                val none = get(http, "$prefix/api/no-such-action")
                assertEquals(404, none.statusCode(), "$prefix: ${none.body()}")
                assertTrue(none.body().contains("\"api.NOT_FOUND\""), "$prefix: ${none.body()}")
            }
        }
    }

    @Test
    fun anUnknownPathInsideAContext_goesToItsPage_andOneAtTheRoot_doesNot() {
        HttpClient.newHttpClient().use { http ->
            val inside = get(http, "/remote.react.kotlin/cart/42")
            assertEquals(302, inside.statusCode(), inside.body())
            assertEquals("/remote.react.kotlin/index.html", inside.headers().firstValue("Location").orElse(null))

            val page = get(http, "/remote.react.kotlin/index.html")
            assertEquals(200, page.statusCode(), page.body())

            val atTheRoot = get(http, "/no-such-page")
            assertEquals(404, atTheRoot.statusCode(), atTheRoot.body())
        }
    }

    @Test
    fun aDownloadUnderAContext_isTheRemoteHostsToAnswer_notItsPages() {
        HttpClient.newHttpClient().use { http ->
            // no session has this route, so no address it signs: the download route's own refusal, not the page
            val download = get(http, "/remote.react.kotlin/dispatcher/no-route/download/1?exp=0&sig=x")
            assertEquals(404, download.statusCode(), download.body())
            assertEquals(null, download.headers().firstValue("Location").orElse(null))
            assertEquals("no-cache, no-store", download.headers().firstValue("Cache-Control").orElse(null))
        }
    }
}
