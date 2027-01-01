package br.com.wdc.store.backend.controller

import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import br.com.wdc.store.backend.BackendServer
import br.com.wdc.store.domain.StoreConfig
import br.com.wdc.store.domain.product.Product
import br.com.wdc.store.domain.product.ProductCriteria
import br.com.wdc.store.domain.product.ProductRepository
import br.com.wdc.store.persistence.repository.product.ProductImageCache
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import javax.imageio.ImageIO
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test

/**
 * `GET /image/product/{productId}.png` as a browser uses it, from the whole backend: the image in the size a screen
 * asks for, and the headers a cache revalidates it with. Written through the server's repository: a new picture
 * reaches what it serves.
 */
class ProductImageEndpointTest {

    companion object {
        private lateinit var workDir: Path
        private lateinit var server: BackendServer
        private var port = 0

        @JvmStatic
        @BeforeAll
        fun startServer() {
            System.setProperty("java.awt.headless", "true")
            JsonOutputFactory.installCommon()
            JsonInputFactory.installCommon()
            workDir = Files.createTempDirectory("product-image")
            val config = Files.createDirectories(workDir.resolve("config"))
            Files.writeString(
                config.resolve("application.toml"),
                """
                [database]
                url = "jdbc:h2:mem:product-image;DB_CLOSE_DELAY=-1"

                [security]
                jwt.secret = "product-image-test-secret-of-forty-bytes-long"
                """.trimIndent(),
            )
            port = ServerSocket(0).use { it.localPort }
            StoreConfig.Internals.load(workDir)
            // the image cache is static and keyed by product id, which another database of the run may have used
            ProductImageCache.clear()
            server = BackendServer(port)
            server.start()
        }

        @JvmStatic
        @AfterAll
        fun stopServer() {
            if (::server.isInitialized) server.stop()
            workDir.toFile().deleteRecursively()
        }
    }

    /** The server's own repository, in process: to arrange the products a test asks for. */
    private val productRepo: ProductRepository get() = ProductRepository.BEAN.get()

    private val http = HttpClient.newHttpClient()

    /** [path] is `"<productId>/image"`, with the query after it: `"7/image?size=50"`. */
    private fun get(path: String, ifNoneMatch: String? = null): HttpResponse<ByteArray> {
        val (productId, query) = path.split("/image", limit = 2)
        val builder = HttpRequest.newBuilder(URI("http://127.0.0.1:$port/image/product/$productId.png$query"))
        ifNoneMatch?.let { builder.header("If-None-Match", it) }
        return http.send(builder.GET().build(), HttpResponse.BodyHandlers.ofByteArray())
    }

    /** An opaque PNG: scaled, the server writes one with transparency, so a scaled answer is never these bytes. */
    private fun png(width: Int, height: Int): ByteArray {
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        for (x in 0 until width) for (y in 0 until height) image.setRGB(x, y, (x * 31 + y * 17) and 0xffffff)
        val out = ByteArrayOutputStream()
        ImageIO.write(image, "PNG", out)
        return out.toByteArray()
    }

    private fun sizeOf(bytes: ByteArray): Pair<Int, Int> {
        val image = ImageIO.read(ByteArrayInputStream(bytes))
        assertNotNull(image, "the answer is an image")
        return image.width to image.height
    }

    /** A new product — its key is the server's — with [image], or without one. */
    private fun productWith(image: ByteArray?): Long = runBlocking {
        val product = Product().apply { name = "Pictured"; price = 9.75; description = "d" }
        assertTrue(productRepo.insert(product))
        val id = product.id!!
        if (image != null) {
            val stored = productRepo.updateImage(
                productId = id,
                image = image,
            )
            assertTrue(stored)
        }
        id
    }

    // :: The size asked for

    @Test
    fun aSizeAskedFor_answersThePictureScaledToIt_keepingItsProportions() {
        val original = png(200, 100)
        val id = productWith(original)

        val small = get("$id/image?size=50")
        assertEquals(200, small.statusCode())
        assertTrue(small.headers().firstValue("Content-Type").orElse("").startsWith("image/png"))
        assertEquals(50 to 25, sizeOf(small.body()))

        // the same again, now from what the server kept
        assertEquals(50 to 25, sizeOf(get("$id/image?size=50").body()))
    }

    @Test
    fun thePicture_isImagePng_withNoCharset() {
        val id = productWith(png(64, 32))

        for (path in listOf("$id/image", "$id/image?size=16")) {
            val answer = get(path)
            assertEquals(200, answer.statusCode(), path)
            assertEquals("image/png", answer.headers().firstValue("Content-Type").orElse(null), path)
            // answered beside the API, with its time
            assertTrue(answer.headers().firstValue("Server-Timing").orElse("").startsWith("total;dur="), path)
        }
    }

    @Test
    fun theFullPicture_isStillServed_afterAScaledOneWasAsked() {
        val original = png(200, 100)
        val id = productWith(original)

        assertEquals(50 to 25, sizeOf(get("$id/image?size=50").body()))
        assertArrayEquals(original, get("$id/image").body(), "without a size: the picture as it was stored")
        assertEquals(100 to 50, sizeOf(get("$id/image?size=100").body()), "and each size is its own")
        assertArrayEquals(original, get("$id/image").body())
    }

    @Test
    fun aProductNumberWithSpacesAround_isReadAsTheNumber() {
        val original = png(64, 32)
        val id = productWith(original)

        assertArrayEquals(original, get("%20$id%C2%A0/image").body(), "a space and a no-break space around the number")
    }

    @Test
    fun aPicture_isNeverEnlarged() {
        val original = png(64, 32)
        val id = productWith(original)

        assertArrayEquals(original, get("$id/image?size=65").body(), "larger than the picture")
        assertArrayEquals(original, get("$id/image?size=64").body(), "exactly its larger side: nothing to scale")
        assertEquals(63 to 31, sizeOf(get("$id/image?size=63").body()), "one less: scaled")
    }

    @Test
    fun theSizeAskedFor_isHeldBetween16And1024() {
        val small = productWith(png(64, 32))
        assertEquals(16 to 8, sizeOf(get("$small/image?size=1").body()), "below the floor: the floor")
        assertEquals(16 to 8, sizeOf(get("$small/image?size=-300").body()))

        val wide = productWith(png(2048, 4))
        assertEquals(1024 to 2, sizeOf(get("$wide/image?size=5000").body()), "above the ceiling: the ceiling")
    }

    @Test
    fun aThinPicture_keepsAtLeastOnePixelOnItsShortSide() {
        val id = productWith(png(512, 2))
        assertEquals(16 to 1, sizeOf(get("$id/image?size=16").body()))
    }

    @Test
    fun aSizeThatIsNoNumber_isRefused_withItsCode() {
        val id = productWith(png(64, 32))

        val answer = get("$id/image?size=small")
        assertEquals(400, answer.statusCode())
        assertTrue(String(answer.body()).contains("\"code\":\"api.INVALID_INPUT\""), String(answer.body()))
        // no size at all is the full picture
        assertEquals(200, get("$id/image?size=").statusCode())
    }

    @Test
    fun bytesThatAreNoPicture_areServedAsTheyAre_whateverTheSize() {
        val bytes = ByteArray(40) { (it * 7).toByte() }
        val id = productWith(bytes)

        val answer = get("$id/image?size=32")
        assertEquals(200, answer.statusCode())
        assertArrayEquals(bytes, answer.body())
    }

    @Test
    fun aProductWithoutAPicture_answers204_alsoWhenASizeIsAsked() {
        val id = productWith(null)

        assertEquals(204, get("$id/image").statusCode())
        assertEquals(204, get("$id/image?size=64").statusCode())
    }

    @Test
    fun aProductThatDoesNotExist_is404_andAKeyThatIsNoNumber_is400_withOrWithoutASize() {
        assertEquals(404, get("${Long.MAX_VALUE}/image").statusCode())
        assertEquals(404, get("${Long.MAX_VALUE}/image?size=64").statusCode())
        assertEquals(400, get("abc/image").statusCode())
        assertEquals(400, get("abc/image?size=64").statusCode())
    }

    @Test
    fun aNewPicture_replacesTheScaledOnesToo() {
        val id = productWith(png(200, 100))
        assertEquals(50 to 25, sizeOf(get("$id/image?size=50").body()))
        assertEquals(100 to 50, sizeOf(get("$id/image?size=100").body()))

        // another shape, so that a scaled copy of the old one left behind would show
        val replacement = png(100, 200)
        val replaced = runBlocking {
            productRepo.updateImage(
                productId = id,
                image = replacement,
            )
        }
        assertTrue(replaced)

        assertEquals(25 to 50, sizeOf(get("$id/image?size=50").body()))
        assertEquals(50 to 100, sizeOf(get("$id/image?size=100").body()))
        assertArrayEquals(replacement, get("$id/image").body())
    }

    @Test
    fun aNewPictureOfOneProduct_leavesTheOthersAsTheyWere() {
        val one = productWith(png(200, 100))
        val originalOfOther = png(100, 50)
        val other = productWith(originalOfOther)
        assertEquals(50 to 25, sizeOf(get("$one/image?size=50").body()))
        assertEquals(50 to 25, sizeOf(get("$other/image?size=50").body()))

        val replaced = runBlocking {
            productRepo.updateImage(
                productId = one,
                image = png(100, 200),
            )
        }
        assertTrue(replaced)

        assertEquals(50 to 25, sizeOf(get("$other/image?size=50").body()))
        assertArrayEquals(originalOfOther, get("$other/image").body())
    }

    // :: Revalidation

    @Test
    fun theETag_isTheStartOfThePicturesSha256_inHex_quoted() {
        // bytes with the high bit set and bytes below 16: each one is two hex digits
        val bytes = ByteArray(64) { (it * 37 + 200).toByte() }
        val id = productWith(bytes)

        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val expected = "\"" + digest.take(16).joinToString("") { "%02x".format(it) } + "\""

        val answer = get("$id/image")
        assertEquals(expected, answer.headers().firstValue("ETag").orElse(null))
        assertEquals("no-cache", answer.headers().firstValue("Cache-Control").orElse(null))
    }

    @Test
    fun aScaledPicture_hasAnETagOfItsOwn() {
        val id = productWith(png(200, 100))

        val full = get("$id/image").headers().firstValue("ETag").orElse(null)
        val scaled = get("$id/image?size=50").headers().firstValue("ETag").orElse(null)
        assertNotNull(full)
        assertNotNull(scaled)
        assertNotEquals(full, scaled)
        assertEquals(304, get("$id/image?size=50", ifNoneMatch = scaled).statusCode())
        assertEquals(200, get("$id/image?size=50", ifNoneMatch = full).statusCode(), "the full picture's tag is not the scaled one's")
    }

    @Test
    fun ifNoneMatch_takesAListOfTags_andA304CarriesTheTagAndNoBody() {
        val id = productWith(byteArrayOf(5, 6, 7, 8))
        val etag = get("$id/image").headers().firstValue("ETag").orElse(null)
        assertNotNull(etag)

        val revalidated = get("$id/image", ifNoneMatch = "\"0000\" ,  $etag")
        assertEquals(304, revalidated.statusCode())
        assertEquals(0, revalidated.body().size)
        assertEquals(etag, revalidated.headers().firstValue("ETag").orElse(null))
        assertEquals("no-cache", revalidated.headers().firstValue("Cache-Control").orElse(null))

        // a tag that only contains, or is contained in, the picture's is another tag
        val inner = etag!!.trim('"')
        assertEquals(200, get("$id/image", ifNoneMatch = "\"0000\", \"${inner.dropLast(1)}\"").statusCode())
        assertEquals(200, get("$id/image", ifNoneMatch = inner).statusCode(), "without its quotes")
    }

    @Test
    fun theImageOfADeletedProduct_isGoneWithIt() {
        val id = productWith(png(8, 8))
        // served once, in two sizes: this instance keeps them
        assertEquals(200, get("$id/image").statusCode())
        assertEquals(200, get("$id/image?size=4").statusCode())

        val deleted = runBlocking { productRepo.delete(ProductCriteria().withProductId(id)) }
        assertEquals(1, deleted)

        // the route is public: what was deleted must not keep being served to anyone who asks
        assertEquals(404, get("$id/image").statusCode())
        assertEquals(404, get("$id/image?size=4").statusCode())
    }
}
