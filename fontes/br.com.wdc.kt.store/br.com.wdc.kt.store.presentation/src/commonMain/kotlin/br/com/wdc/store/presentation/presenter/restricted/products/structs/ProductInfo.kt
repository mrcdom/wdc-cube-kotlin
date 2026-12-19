package br.com.wdc.store.presentation.presenter.restricted.products.structs

import br.com.wdc.store.api.product.ProductStructs.ProductItem
import br.com.wdc.framework.cube.ScopeValue
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput

class ProductInfo : ScopeValue {

    var id: Long = 0
    var image: String? = null
    var name: String? = null
    var description: String? = null
    var price: Double = 0.0

    override fun writeJson(json: ExtensibleObjectOutput) {
        json.beginObject()
        json.name("id").value(id)
        json.name("image").value(image)
        json.name("name").value(name)
        json.name("description").value(description)
        json.name("price").value(price)
        json.endObject()
    }

    companion object {
        /**
         * A product as the server sent it. A list brings no description, and a product without one neither: it stays
         * `null`, and each view decides; no made-up text.
         */
        fun of(product: ProductItem): ProductInfo = ProductInfo().also {
            it.id = product.id
            it.name = product.name
            it.price = product.price
            it.description = product.description
            it.image = imageOf(product.id)
        }

        private fun imageOf(productId: Long) = "image/product/$productId.png"
    }
}
