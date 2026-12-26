package br.com.wdc.store.backend

import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import br.com.wdc.store.api.product.ProductImageUpdate
import br.com.wdc.store.api.rest.StoreApiRoutes
import br.com.wdc.store.domain.StoreConfig
import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The whole backend, whose last handler answers every other failure with a 500: a request larger than the web server
 * takes is still refused as too large (413), not as the server's mistake.
 */
class RequestSizeLimitTest {

    private lateinit var workDir: Path
    private lateinit var server: JavalinApplication
    private var port = 0

    @BeforeTest
    fun setUp() {
        JsonOutputFactory.installCommon()
        JsonInputFactory.installCommon()
        workDir = Files.createTempDirectory("request-size-limit")
        val config = Files.createDirectories(workDir.resolve("config"))
        Files.writeString(
            config.resolve("application.toml"),
            """
            [database]
            url = "jdbc:h2:mem:request-size-limit;DB_CLOSE_DELAY=-1"

            [security]
            jwt.secret = "request-size-limit-test-secret-of-forty-bytes"
            """.trimIndent(),
        )
        StoreConfig.Internals.useWorkDir(workDir)
        port = ServerSocket(0).use { it.localPort }
        server = JavalinApplication(StoreConfig.Internals.loadConfig(), port)
        server.start()
    }

    @AfterTest
    fun tearDown() {
        if (::server.isInitialized) server.stop()
        workDir.toFile().deleteRecursively()
    }

    private fun challenge(http: HttpClient, body: String): HttpResponse<String> = http.send(
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/api/auth/challenge"))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build(),
        HttpResponse.BodyHandlers.ofString(),
    )

    @Test
    fun aRequestTooLarge_isA413() {
        HttpClient.newHttpClient().use { http ->
            val tooLarge = challenge(http, """{"userName":"${"y".repeat(StoreApiRoutes.MAX_REQUEST_SIZE.toInt())}"}""")
            assertEquals(413, tooLarge.statusCode(), tooLarge.body())
            // and a request that fits is answered as usual
            val fits = challenge(http, """{"userName":"jdoe"}""")
            assertEquals(200, fits.statusCode(), fits.body())
        }
    }

    @Test
    fun theLargestImage_inBase64_fits() {
        HttpClient.newHttpClient().use { http ->
            val image = Base64.getEncoder().encodeToString(ByteArray(ProductImageUpdate.MAX_IMAGE))
            val answer = http.send(
                HttpRequest.newBuilder(URI("http://localhost:$port/api/products/1/image"))
                    .header("Content-Type", "application/json")
                    .PUT(HttpRequest.BodyPublishers.ofString("""{"image":"$image"}"""))
                    .build(),
                HttpResponse.BodyHandlers.ofString(),
            )
            // read whole and then refused for want of a session, not as too large
            assertEquals(401, answer.statusCode(), answer.body())
        }
    }
}
