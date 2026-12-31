package br.com.wdc.store.backend.controller

import br.com.wdc.framework.api.ApiErrorBody
import br.com.wdc.framework.commons.serialization.JsonStreamReader
import br.com.wdc.framework.domain.exception.NotFoundException
import br.com.wdc.store.persistence.repository.product.ProductImageScaling
import io.javalin.Javalin
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.sql.SQLTransientConnectionException
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.BeforeAll

/**
 * A product's image over HTTP: the PNG with its `ETag`, `304` to a client that holds the current one, a new `ETag`
 * once the image changes, scaled when asked (`?size=`); `204` for a product without an image, `404` for no product,
 * `400` for an address that names no number.
 */
class ImageControllerTest {

    companion object {
        @JvmStatic
        @BeforeAll
        fun headless() {
            System.setProperty("java.awt.headless", "true")
        }
    }

    /** The products: 1 has a 200×100 image, 2 has none; any other does not exist. */
    private val images = HashMap<Long, ByteArray?>()

    private lateinit var app: Javalin
    private var port = 0

    @BeforeTest
    fun start() {
        images[1L] = png(200, 100)
        images[2L] = null
        app = Javalin.create { config ->
            ImageController.configure(config) { productId, size ->
                if (productId == 9L) {
                    throw IllegalStateException("the data", SQLTransientConnectionException("down", "08001"))
                }
                if (productId == 10L) {
                    throw IllegalStateException("a bug")
                }
                if (!images.containsKey(productId)) {
                    throw NotFoundException("Product not found: $productId")
                }
                val image = images[productId]
                if (image == null || size == null) image else ProductImageScaling.scaled(image, size)
            }
        }
        app.start("127.0.0.1", 0)
        port = app.port()
    }

    @AfterTest
    fun stop() {
        app.stop()
    }

    // :: the image

    @Test
    fun anImage_isServedAsPng_withItsETag_revalidatedOnEveryUse() {
        val response = get("/image/product/1.png", null)

        assertEquals(200, response.statusCode())
        assertEquals("image/png", header(response, "Content-Type"))
        assertEquals("no-cache", header(response, "Cache-Control"))
        assertContentEquals(images[1L], response.body())
        assertEquals(ImageController.etagOf(images[1L]!!), header(response, "ETag"))
    }

    @Test
    fun everyAnswer_carriesTheHeadersOfTheApi_aRefusalToo() {
        for (path in arrayOf("/image/product/1.png", "/image/product/x.png")) {
            val response = get(path, null)
            assertEquals("nosniff", header(response, "X-Content-Type-Options"), path)
            assertEquals("DENY", header(response, "X-Frame-Options"), path)
            assertEquals("no-referrer", header(response, "Referrer-Policy"), path)
        }
    }

    @Test
    fun underAFrontendsContext_too() {
        val response = get("/react/image/product/1.png", null)

        assertEquals(200, response.statusCode())
        assertContentEquals(images[1L], response.body())
    }

    @Test
    fun theCurrentETag_getsA304_withoutTheImage() {
        val etag = header(get("/image/product/1.png", null), "ETag")

        val response = get("/image/product/1.png", "\"other\", $etag")

        assertEquals(304, response.statusCode())
        assertEquals(0, response.body().size)
        assertEquals(etag, header(response, "ETag"))
    }

    @Test
    fun aChangedImage_hasAnotherETag_andTheOldOneGetsTheNewImage() {
        val old = header(get("/image/product/1.png", null), "ETag")
        val oldScaled = header(get("/image/product/1.png?size=50", null), "ETag")
        images[1L] = png(300, 300)

        val response = get("/image/product/1.png", old)
        val scaled = get("/image/product/1.png?size=50", oldScaled)

        assertEquals(200, response.statusCode())
        assertNotEquals(old, header(response, "ETag"))
        assertContentEquals(images[1L], response.body())
        assertEquals(200, scaled.statusCode(), "scaled again from the new image")
        assertEquals(50, read(scaled.body()).height)
    }

    // :: scaled

    @Test
    fun aSize_scalesTheLongerSide_keepingTheProportion() {
        val response = get("/image/product/1.png?size=50", null)

        assertEquals(200, response.statusCode())
        val image = read(response.body())
        assertEquals(50, image.width)
        assertEquals(25, image.height)
        assertEquals(ImageController.etagOf(response.body()), header(response, "ETag"))
        assertEquals(304, get("/image/product/1.png?size=50", header(response, "ETag")).statusCode())
    }

    @Test
    fun aSizeOutsideTheRange_isBroughtToItsEnd() {
        val small = read(get("/image/product/1.png?size=1", null).body())
        assertEquals(ImageController.MIN_SIZE, small.width)

        val large = get("/image/product/1.png?size=99999", null)
        assertContentEquals(images[1L], large.body(), "no larger than it is")
    }

    @Test
    fun theNumbers_areReadWithoutTheSpaceAroundThem_aNoBreakSpaceIncluded() {
        val response = get("/image/product/%201%C2%A0.png?size=%C2%A050", null)
        assertEquals(200, response.statusCode())
        assertEquals(header(get("/image/product/1.png?size=50", null), "ETag"), header(response, "ETag"))
    }

    // :: no image

    @Test
    fun aProductWithoutAnImage_is204() {
        assertEquals(204, get("/image/product/2.png", null).statusCode())
    }

    @Test
    fun noSuchProduct_is404_withItsCode() {
        assertFailure(get("/image/product/3.png", null), 404, "api.NOT_FOUND")
    }

    @Test
    fun anAddressWithoutANumber_is400_withItsCode() {
        assertFailure(get("/image/product/abc.png", null), 400, "api.INVALID_INPUT")
        assertFailure(get("/image/product/1.png?size=big", null), 400, "api.INVALID_INPUT")
        assertFailure(get("/image/product/1.png?size=50&size=100", null), 400, "api.INVALID_INPUT")
    }

    @Test
    fun theDatabaseOut_is503_andAnythingElse500_eachWithItsCode() {
        assertFailure(get("/image/product/9.png", null), 503, "api.UNAVAILABLE")
        assertFailure(get("/image/product/10.png", null), 500, "api.INTERNAL")
    }

    private fun assertFailure(response: HttpResponse<ByteArray>, status: Int, code: String) {
        assertEquals(status, response.statusCode())
        assertEquals("application/json", header(response, "Content-Type"))
        val body = ApiErrorBody.read(JsonStreamReader(String(response.body(), Charsets.UTF_8)))
        assertEquals(code, body.code)
    }

    // -------------------------------------------------------------------------

    private fun get(path: String, ifNoneMatch: String?): HttpResponse<ByteArray> {
        val request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path"))
        if (ifNoneMatch != null) {
            request.header("If-None-Match", ifNoneMatch)
        }
        return HttpClient.newHttpClient().use { http -> http.send(request.build(), HttpResponse.BodyHandlers.ofByteArray()) }
    }

    private fun header(response: HttpResponse<*>, name: String): String? = response.headers().firstValue(name).orElse(null)

    private fun png(width: Int, height: Int): ByteArray {
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        image.setRGB(0, 0, if (width == height) 0xff00ff00.toInt() else 0xffff0000.toInt())
        val out = ByteArrayOutputStream()
        ImageIO.write(image, "PNG", out)
        return out.toByteArray()
    }

    private fun read(png: ByteArray): BufferedImage {
        val image = ImageIO.read(ByteArrayInputStream(png))
        assertNotNull(image, "a PNG")
        assertTrue(image.width > 0)
        return image
    }
}
