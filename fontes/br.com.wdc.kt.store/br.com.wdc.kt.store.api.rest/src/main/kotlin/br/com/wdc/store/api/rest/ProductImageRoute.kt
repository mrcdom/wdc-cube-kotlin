package br.com.wdc.store.api.rest

import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.domain.exception.InvalidRequestException
import br.com.wdc.framework.domain.exception.NotFoundException
import br.com.wdc.framework.rest.RestApi
import br.com.wdc.framework.rest.error.RequestParameterException
import br.com.wdc.framework.rest.RestCall
import br.com.wdc.framework.rest.RestResponse
import br.com.wdc.framework.rest.openapi.OperationDoc
import br.com.wdc.store.domain.product.ProductRepository
import br.com.wdc.store.persistence.repository.product.ProductImageCache
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import javax.imageio.ImageIO

/**
 * A product's image, for a page to show: `GET /image/product/{productId}.png`, public. It is not an action: a page
 * points an `<img>` at it, and what an image needs — its own content type, `ETag` and `304`, a size to scale it to
 * (`?size=`, 16 to 1024 pixels on the longer side; a number outside is brought into it, anything else is refused)
 * — is HTTP's, not an action's. What was read, original and scaled, is kept in [ProductImageCache], which the
 * repository clears when the image changes.
 *
 * `204` when the product has no image. A failure goes through the API's exception map and has its code, in an
 * [br.com.wdc.framework.api.ApiErrorBody]: `400` (`api.INVALID_INPUT`) when the address names no number or `size`
 * is none, `404` (`api.NOT_FOUND`) when there is no such product, `503` (`api.UNAVAILABLE`) when the database is
 * out, `500` (`api.INTERNAL`) otherwise.
 */
internal object ProductImageRoute {

    const val PATH = "/image/product/{productId}.png"

    private val LOG = Log.getLogger("ProductImageRoute")
    private fun repo(): ProductRepository = ProductRepository.BEAN.get()

    fun register(routes: RestApi.Routes) {
        routes.get(PATH, public = true, doc = { describe(this) }) { fetchImage(it) }
    }

    private fun describe(doc: OperationDoc) {
        doc.tags("product")
        doc.summary = "A product's image"
        doc.operationId = "productImage"
        doc.description = "The image as PNG, scaled to `size` pixels on its longer side when asked (16 to 1024; a " +
            "number outside is brought into it). Revalidated by `ETag`: `If-None-Match` with the current one answers " +
            "304. Public: an `<img>` points at it."
        doc.path("productId", Long::class.java, "The product")
        doc.query("size", Int::class.java, "Pixels on the longer side, 16 to 1024; the original without it")
        doc.header("If-None-Match", description = "The `ETag` of the image already held")
        doc.response("200", mapOf("description" to "The image", "content" to mapOf("image/png" to mapOf("schema" to mapOf("type" to "string", "format" to "binary")))))
        doc.response(204, description = "The product has no image")
        doc.response(304, description = "The image held is the current one")
        doc.failure(400, "`api.INVALID_INPUT`: the address names no product number, or `size` is no number")
        doc.failure(404, "`api.NOT_FOUND`: no such product")
        doc.failure(503, "`api.UNAVAILABLE`: the database is out of reach")
        doc.failure(500, "`api.INTERNAL`: anything else went wrong")
    }

    private suspend fun fetchImage(call: RestCall): Any? {
        val id = call.path("productId").trim().toLongOrNull() ?: throw InvalidRequestException("The address names no product number")
        // a size that is not a number is refused (400); one outside 16..1024 is brought into it
        val size = call.query("size")?.takeIf { it.isNotBlank() }?.let {
            (it.trim().toIntOrNull() ?: throw RequestParameterException("size", "size is not a number")).coerceIn(16, 1024)
        }
        val cacheKey = if (size != null) "${id}_$size" else "$id"

        // taken before the read: an image changed meanwhile is not put back by this read, which saw the old one
        val generation = ProductImageCache.generation()
        val resultBytes: ByteArray? = ProductImageCache[cacheKey] ?: try {
            val originalBytes = ProductImageCache["$id"] ?: repo().fetchImage(id)?.also { bytes ->
                ProductImageCache.put("$id", bytes, generation)
            }
            if (originalBytes != null && size != null) {
                val resized = resizeImage(originalBytes, size)
                ProductImageCache.put(cacheKey, resized, generation)
                resized
            } else {
                originalBytes
            }
        } catch (e: NotFoundException) {
            throw e // 404: the product doesn't exist (204 is "no image")
        } catch (e: Exception) {
            LOG.error("Fetching product image {}", id, e)
            throw e // through the exception map: an outage is 503, anything else 500, each with its code
        }

        if (resultBytes == null) {
            return RestResponse.noContent()
        }
        // The address stays when the image changes: the browser caches it, but revalidates by ETag on every use.
        val etag = etagOf(resultBytes)
        val headers = mapOf("Cache-Control" to "no-cache", "ETag" to etag)
        if (call.header("If-None-Match")?.split(',')?.any { it.trim() == etag } == true) {
            return RestResponse(304, null, headers)
        }
        return RestResponse(200, resultBytes, headers, contentType = "image/png")
    }

    private fun etagOf(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return "\"" + digest.take(16).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') } + "\""
    }

    private fun resizeImage(originalBytes: ByteArray, targetSize: Int): ByteArray {
        val original = ImageIO.read(ByteArrayInputStream(originalBytes))
            ?: return originalBytes
        val w = original.width
        val h = original.height
        val scale = targetSize.toDouble() / maxOf(w, h)
        if (scale >= 1.0) return originalBytes
        val newW = (w * scale).toInt().coerceAtLeast(1)
        val newH = (h * scale).toInt().coerceAtLeast(1)
        val resized = BufferedImage(newW, newH, BufferedImage.TYPE_INT_ARGB)
        val g = resized.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
        g.drawImage(original, 0, 0, newW, newH, null)
        g.dispose()
        val out = ByteArrayOutputStream()
        ImageIO.write(resized, "PNG", out)
        return out.toByteArray()
    }
}
