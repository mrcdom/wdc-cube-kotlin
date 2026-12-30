package br.com.wdc.store.api.rest

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.server.DatabaseOutage
import br.com.wdc.framework.api.server.OpenApiDocument
import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.domain.exception.NotFoundException
import br.com.wdc.framework.rest.JavalinApiRoutes
import br.com.wdc.store.domain.product.ProductRepository
import io.javalin.config.JavalinConfig
import io.javalin.http.Context
import java.security.MessageDigest
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.runBlocking

/**
 * A product's image, for a page to show: `GET /image/product/{productId}.png`, public. It is not an action: a page
 * points an `<img>` at it, and what an image needs — its own content type, `ETag` and `304`, a size to scale it to
 * (`?size=`, 16 to 1024 pixels on the longer side; a number outside is brought into it, anything else is refused)
 * — is HTTP's, not an action's. The image comes from the repository ([ProductRepository.fetchImage]), which keeps
 * what it read, original and scaled, until the image changes.
 *
 * It answers as the actions do, beside them ([JavalinApiRoutes.beside]): the whole body received first, the security
 * headers and `Server-Timing`. `204` when the product has no image. A failure has its code, in an
 * [br.com.wdc.framework.api.ApiErrorBody]: `400` (`api.INVALID_INPUT`) when the address names no number or `size`
 * is none, `404` (`api.NOT_FOUND`) when there is no such product, `503` (`api.UNAVAILABLE`) when the database is
 * out, `500` (`api.INTERNAL`) otherwise.
 */
internal object ProductImageRoute {

    const val PATH = "/image/product/{productId}.png"

    private const val MIN_SIZE = 16
    private const val MAX_SIZE = 1024

    private val LOG = Log.getLogger("ProductImageRoute")
    private fun repo(): ProductRepository = ProductRepository.BEAN.get()

    /** Serves the images at `<root>/image/product/{productId}.png`. */
    fun configure(config: JavalinConfig, root: String) {
        val path = root + PATH
        config.routes.get(path) { ctx ->
            try {
                serve(ctx)
            } catch (failure: ApiException) {
                JavalinApiRoutes.answerFailure(ctx, failure)
            }
        }
        JavalinApiRoutes.beside(config, path)
    }

    private fun serve(ctx: Context) {
        val id = ctx.pathParam("productId").trim().toLongOrNull()
            ?: throw ApiException(Api.Error.INVALID_INPUT, "The address names no product number")
        // a size that is not a number is refused (400); one outside 16..1024 is brought into it
        val sizes = ctx.queryParams("size")
        if (sizes.size > 1) throw ApiException(Api.Error.INVALID_INPUT, "size takes one value, and got ${sizes.size}")
        val size = sizes.firstOrNull()?.takeIf { it.isNotBlank() }?.let {
            (it.trim().toIntOrNull() ?: throw ApiException(Api.Error.INVALID_INPUT, "size is not a number"))
                .coerceIn(MIN_SIZE, MAX_SIZE)
        }
        val bytes = fetch(id, size)
        if (bytes == null) {
            ctx.status(204)
            return
        }
        // The address stays when the image changes: the browser caches it, but revalidates by ETag on every use.
        val etag = etagOf(bytes)
        ctx.header("Cache-Control", "no-cache")
        ctx.header("ETag", etag)
        if (ctx.header("If-None-Match")?.split(',')?.any { it.trim() == etag } == true) {
            ctx.status(304)
            return
        }
        ctx.contentType("image/png")
        ctx.result(bytes)
    }

    /** The image of the product [id], scaled to [size]; `null` when it has none. */
    private fun fetch(id: Long, size: Int?): ByteArray? = try {
        runBlocking { repo().fetchImage(id, size) }
    } catch (_: NotFoundException) {
        // 404: the product doesn't exist (204 is "no image")
        throw ApiException(Api.Error.NOT_FOUND)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        if (DatabaseOutage.isOutage(e)) {
            LOG.warn("Fetching product image {}: the data is out of reach", id, e)
            throw ApiException(Api.Error.UNAVAILABLE, cause = e)
        }
        LOG.error("Fetching product image {}", id, e)
        throw ApiException(Api.Error.INTERNAL, cause = e)
    }

    private fun etagOf(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return "\"" + digest.take(16).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') } + "\""
    }

    /**
     * The route as the API's document says it ([OpenApiDocument.path]), with its own server: it is not under the
     * actions' `/api`.
     */
    fun documented(): Map<String, Any?> = linkedMapOf(
        "servers" to listOf(mapOf("url" to "/")),
        "get" to linkedMapOf(
            "tags" to listOf("product"),
            "summary" to "A product's image",
            "description" to "The image as PNG, scaled to `size` pixels on its longer side when asked (16 to 1024; a " +
                "number outside is brought into it). Revalidated by `ETag`: `If-None-Match` with the current one " +
                "answers 304. Public: an `<img>` points at it.",
            "operationId" to "productImage",
            "parameters" to listOf(
                parameter("productId", "path", mapOf("type" to "integer", "format" to "int64"), "The product"),
                parameter(
                    "size", "query", mapOf("type" to "integer", "format" to "int32"),
                    "Pixels on the longer side, 16 to 1024; the original without it",
                ),
                parameter("If-None-Match", "header", mapOf("type" to "string"), "The `ETag` of the image already held"),
            ),
            "responses" to linkedMapOf(
                "200" to linkedMapOf(
                    "description" to "The image",
                    "content" to mapOf("image/png" to mapOf("schema" to mapOf("type" to "string", "format" to "binary"))),
                ),
                "204" to mapOf("description" to "The product has no image"),
                "304" to mapOf("description" to "The image held is the current one"),
                "400" to OpenApiDocument.failure(
                    "`api.INVALID_INPUT`: the address names no product number, or `size` is no number",
                ),
                "404" to OpenApiDocument.failure("`api.NOT_FOUND`: no such product"),
                "503" to OpenApiDocument.failure("`api.UNAVAILABLE`: the database is out of reach"),
                "500" to OpenApiDocument.failure("`api.INTERNAL`: anything else went wrong"),
            ),
        ),
    )

    /** A parameter as the document writes it; `required` only on the path's, false being the default. */
    private fun parameter(name: String, location: String, schema: Map<String, Any?>, description: String) =
        linkedMapOf<String, Any?>("name" to name, "in" to location).apply {
            if (location == "path") put("required", true)
            put("schema", schema)
            put("description", description)
        }
}
