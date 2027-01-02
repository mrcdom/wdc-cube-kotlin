package br.com.wdc.store.backend.controller

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.server.DatabaseOutage
import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.domain.exception.NotFoundException
import br.com.wdc.framework.rest.JavalinApiRoutes
import br.com.wdc.store.api.rest.doc.StoreApiDocs
import br.com.wdc.store.domain.product.ProductRepository
import io.javalin.config.JavalinConfig
import io.javalin.http.Context
import java.security.MessageDigest
import java.util.HexFormat
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.runBlocking

/**
 * A product's image, for a page to show: `GET /image/product/{productId}.png` (and under a frontend's context,
 * `/<context>/image/product/{productId}.png`), public. It is not an action: a page points an `<img>` at it, and what
 * an image needs — its own content type, `ETag` and `304`, a size to scale it to (`?size=`, [MIN_SIZE] to [MAX_SIZE]
 * pixels on the longer side; a number outside is brought to the nearest end) — is HTTP's, not an action's.
 *
 * The address stays when the image changes: the browser keeps the image (`Cache-Control: no-cache`) but asks again
 * on every use, with the `ETag` it holds — the image's digest, so it follows the image. The image comes from the
 * repository, original or scaled, whose cache keeps both and drops them once the image changes, here or on another
 * instance.
 *
 * It answers as the actions do, beside them ([JavalinApiRoutes.beside]): the whole body received first, the security
 * headers and `Server-Timing`. `204` when the product has no image. A failure has its code, in an
 * [br.com.wdc.framework.api.ApiErrorBody]: `400` (`api.INVALID_INPUT`) when the address names no product number or
 * the size is not a number, `404` (`api.NOT_FOUND`) when there is no such product, `503` (`api.UNAVAILABLE`) when the
 * database is out of reach, `500` (`api.INTERNAL`) otherwise.
 */
class ImageController internal constructor(private val images: Images) {

    /** Where the images come from: the image of a product, scaled to a size or not, `null` when it has none. */
    internal fun interface Images {
        /** @throws NotFoundException when there is no such product */
        fun of(productId: Long, size: Int?): ByteArray?
    }

    private fun handle(ctx: Context) {
        val productId = ctx.pathParam("productId").trim().toLongOrNull()
            ?: return fail(ctx, ApiException(Api.Error.INVALID_INPUT, "The address names no product number"))
        if (ctx.queryParams("size").size > 1) {
            return fail(ctx, ApiException(Api.Error.INVALID_INPUT, "size is given more than once"))
        }
        val size = try {
            sizeOf(ctx.queryParam("size"))
        } catch (_: NumberFormatException) {
            return fail(ctx, ApiException(Api.Error.INVALID_INPUT, "size is not a number"))
        }

        val image = try {
            images.of(productId, size)
        } catch (_: NotFoundException) {
            return fail(ctx, ApiException(Api.Error.NOT_FOUND))
        } catch (e: CancellationException) {
            throw e
        } catch (caught: Exception) {
            if (DatabaseOutage.isOutage(caught)) {
                LOG.warn("Reading the image of product $productId: the data is out of reach", caught)
                fail(ctx, ApiException(Api.Error.UNAVAILABLE))
            } else {
                LOG.error("Reading the image of product $productId", caught)
                fail(ctx, ApiException(Api.Error.INTERNAL))
            }
            return
        }

        if (image == null) {
            ctx.status(204)
            return
        }

        val etag = etagOf(image)
        ctx.header("Cache-Control", "no-cache")
        ctx.header("ETag", etag)
        if (matches(ctx.header("If-None-Match"), etag)) {
            ctx.status(304)
            return
        }
        ctx.contentType("image/png")
        // bytes are bytes: no charset, which the server's default type (JSON) would add
        ctx.res().characterEncoding = null
        ctx.result(image)
    }

    companion object {

        private val LOG = Log.getLogger("ImageController")

        const val MIN_SIZE = 16
        const val MAX_SIZE = 1024

        /** Serves the images of the products, from the repository ([ProductRepository.fetchImage]). */
        fun configure(config: JavalinConfig) {
            // the repository suspends; the web server's thread waits for it
            configure(config) { productId, size -> runBlocking { ProductRepository.BEAN.get().fetchImage(productId, size) } }
        }

        internal fun configure(config: JavalinConfig, images: Images) {
            val controller = ImageController(images)
            for (path in listOf(StoreApiDocs.IMAGE_PATH, "/<context>${StoreApiDocs.IMAGE_PATH}")) {
                // answered as the API answers its own: its headers and its time, on every answer, a refusal included
                JavalinApiRoutes.beside(config, path)
                config.routes.get(path, controller::handle)
            }
        }

        /** Answers [failure]'s status, with its code and text as an action's failure has them. */
        private fun fail(ctx: Context, failure: ApiException) = JavalinApiRoutes.answerFailure(ctx, failure)

        /** The size asked for, brought into [MIN_SIZE]..[MAX_SIZE]; `null` when none. */
        private fun sizeOf(size: String?): Int? {
            if (size.isNullOrBlank()) return null
            return size.trim().toInt().coerceIn(MIN_SIZE, MAX_SIZE)
        }

        /** Whether the `If-None-Match` sent names the current `ETag`. */
        private fun matches(ifNoneMatch: String?, etag: String): Boolean =
            ifNoneMatch?.split(',')?.any { it.trim() == etag } == true

        /** The first 16 bytes of the SHA-256 of the image, in hex, quoted. */
        internal fun etagOf(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            return "\"" + HexFormat.of().formatHex(digest, 0, 16) + "\""
        }
    }
}
