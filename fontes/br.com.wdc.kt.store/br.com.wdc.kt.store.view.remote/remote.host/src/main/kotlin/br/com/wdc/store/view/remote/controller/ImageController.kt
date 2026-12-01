package br.com.wdc.store.view.remote.controller

import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.domain.exception.NotFoundException
import br.com.wdc.store.domain.product.ProductRepository
import io.javalin.config.JavalinConfig
import io.javalin.http.Context
import kotlinx.coroutines.runBlocking

class ImageController {

    companion object {
        private val LOG = Log.getLogger("ImageController")

        fun configure(config: JavalinConfig) {
            val controller = ImageController()
            config.routes.get("/image/product/{productId}.png", controller::handle)
        }
    }

    private fun handle(ctx: Context) {
        // what the address names is the client's to get wrong: no such number, no such product
        val productId = ctx.pathParam("productId").toLongOrNull()
        if (productId == null) {
            ctx.status(400)
            return
        }

        val imageBytes: ByteArray?
        try {
            imageBytes = runBlocking { ProductRepository.BEAN.get().fetchImage(productId) }
        } catch (_: NotFoundException) {
            ctx.status(404)
            return
        } catch (caught: Exception) {
            LOG.error("Processing image request", caught)
            ctx.status(500)
            return
        }

        if (imageBytes == null) {
            ctx.status(204)
            return
        }

        ctx.contentType("image/png")
        ctx.result(imageBytes)
    }
}
