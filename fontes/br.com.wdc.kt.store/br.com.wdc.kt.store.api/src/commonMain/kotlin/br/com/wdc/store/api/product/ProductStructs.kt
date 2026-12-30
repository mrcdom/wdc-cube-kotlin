package br.com.wdc.store.api.product

import br.com.wdc.framework.api.ApiError
import br.com.wdc.framework.api.JsonCodec
import br.com.wdc.framework.api.doc.ApiDoc
import br.com.wdc.framework.commons.serialization.ExtensibleObjectInput
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput
import br.com.wdc.framework.api.CodecFields

/** What more than one action of the products uses. */
object ProductStructs {

    /** The products' failures: `product.NOT_FOUND`, `product.INVALID_PRICE`, `product.INVALID_IMAGE`. */
    enum class Error(override val status: Int, override val message: String) : ApiError {
        NOT_FOUND(404, "No such product."),

        /** A price that is not more than zero, is above the highest one, or has a fraction of a cent. */
        INVALID_PRICE(400, "The price must be more than zero, at most one million dollars, in whole cents."),

        /** An image larger than the largest one, or not a PNG or a JPEG. */
        INVALID_IMAGE(400, "The image must be a PNG or a JPEG of at most 2 MB."),
        ;

        override val subject: String get() = "product"
    }

    /** A product as a screen shows it. */
    @ApiDoc("A product as a screen shows it")
    data class ProductItem(
        @ApiDoc("The product's id") val id: Long,
        @ApiDoc("The product's name") val name: String,
        @ApiDoc("What one unit costs now, in US dollars") val price: Double,
        @ApiDoc("The product's description; absent in a list, and when it has none") val description: String? = null,
    ) {
        companion object Codec : JsonCodec<ProductItem> {
            override fun write(out: ExtensibleObjectOutput, value: ProductItem) {
                out.beginObject()
                out.name("id").value(value.id)
                out.name("name").value(value.name)
                out.name("price").value(value.price)
                if (value.description != null) out.name("description").value(value.description)
                out.endObject()
            }

            override fun read(input: ExtensibleObjectInput): ProductItem {
                val fields = CodecFields(input, "a product")
                return ProductItem(fields.long("id"), fields.string("name"), fields.double("price"), fields.stringOrNull("description"))
            }
        }
    }
}
