package br.com.wdc.store.presentation.presenter.restricted.products.structs

import br.com.wdc.store.api.product.ProductStructs.ProductItem
import br.com.wdc.framework.cube.ScopeValue
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput

/** A product as a scope shows it. Equal by value: the same product loaded again is no change to the field that holds it. */
data class ProductInfo(
    val id: Long = 0,
    val image: String? = null,
    val name: String? = null,
    val description: String? = null,
    val price: Double = 0.0,
) : ScopeValue {

    override fun writeJson(json: ExtensibleObjectOutput) {
        json.beginObject()
        json.name("id").value(id)
        // a null is left out, as in Java: a structure arrives whole, so absent and null read the same
        image?.let { json.name("image").value(it) }
        name?.let { json.name("name").value(it) }
        description?.let { json.name("description").value(it) }
        json.name("price").value(price)
        json.endObject()
    }

    companion object {
        /**
         * A product as the server sent it. A list brings no description, and a product without one neither: it stays
         * `null`, and each view decides; no made-up text.
         */
        fun of(product: ProductItem): ProductInfo = ProductInfo(
            id = product.id,
            image = imageOf(product.id),
            name = product.name,
            description = product.description,
            price = product.price,
        )

        private fun imageOf(productId: Long) = "image/product/$productId.png"
    }
}
