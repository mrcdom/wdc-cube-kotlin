package br.com.wdc.store.test.repository

import kotlin.test.assertContentEquals
import br.com.wdc.store.domain.product.ProductCriteria
import br.com.wdc.store.domain.product.Product
import br.com.wdc.store.test.util.RestTestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.MessageDigest
import javax.imageio.ImageIO
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

/**
 * `GET /api/repo/product/{id}/image` as a browser uses it: the image in the size a screen asks for, and the headers
 * a cache revalidates it with.
 */
class ProductImageEndpointTest {

    companion object {
        private val env = RestTestEnvironment("wedocode-store-rest-product-image")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)
    }

    private val http = HttpClient.newHttpClient()

    private fun get(path: String, ifNoneMatch: String? = null): HttpResponse<ByteArray> {
        val builder = HttpRequest.newBuilder(URI("http://127.0.0.1:${env.port}/api/repo/product/$path"))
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
        assertTrue(env.productRepo.insert(product))
        val id = product.id!!
        if (image != null) {
            val stored = env.productRepo.updateImage(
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
    fun theFullPicture_isStillServed_afterAScaledOneWasAsked() {
        val original = png(200, 100)
        val id = productWith(original)

        assertEquals(50 to 25, sizeOf(get("$id/image?size=50").body()))
        assertArrayEquals(original, get("$id/image").body(), "without a size: the picture as it was stored")
        assertEquals(100 to 50, sizeOf(get("$id/image?size=100").body()), "and each size is its own")
        assertArrayEquals(original, get("$id/image").body())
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
    fun aSizeThatIsNoNumber_isTheFullPicture() {
        val original = png(64, 32)
        val id = productWith(original)

        val answer = get("$id/image?size=small")
        assertEquals(200, answer.statusCode())
        assertArrayEquals(original, answer.body())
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
            env.productRepo.updateImage(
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
            env.productRepo.updateImage(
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

        val deleted = runBlocking { env.productRepo.delete(ProductCriteria().withProductId(id)) }
        assertEquals(1, deleted)

        // the route is public: what was deleted must not keep being served to anyone who asks
        assertEquals(404, get("$id/image").statusCode())
        assertEquals(404, get("$id/image?size=4").statusCode())
    }

    @Test
    fun anImageSentTwiceAsOneCall_isWrittenOnce() {
        val id = productWith(null)
        fun put(image: ByteArray, requestId: String): Int {
            val request = HttpRequest.newBuilder(URI("http://127.0.0.1:${env.port}/api/repo/product/$id/image"))
                .header("Content-Type", "application/octet-stream")
                .header("X-Client-Id", "image-once")
                .header("X-Request-Id", requestId)
                .PUT(HttpRequest.BodyPublishers.ofByteArray(image))
                .build()
            return http.send(request, HttpResponse.BodyHandlers.ofString()).statusCode()
        }
        val first = png(8, 8)
        val other = png(4, 4)

        // the copy a client sends again by itself has the first one's id: it is answered, and not carried out
        assertEquals(200, put(first, "call-1"))
        assertEquals(200, put(other, "call-1"))
        assertContentEquals(first, get("$id/image").body())

        // another call, another id: carried out
        assertEquals(200, put(other, "call-2"))
        assertContentEquals(other, get("$id/image").body())
    }
}
