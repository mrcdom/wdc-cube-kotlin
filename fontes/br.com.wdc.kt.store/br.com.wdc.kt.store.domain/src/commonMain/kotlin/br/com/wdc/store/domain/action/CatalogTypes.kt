package br.com.wdc.store.domain.action

import br.com.wdc.framework.commons.serialization.ExtensibleObjectInput
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput
import br.com.wdc.framework.domain.action.ActionCodec
import br.com.wdc.framework.domain.doc.ApiDoc

/** A product as a list shows it: no description. */
@ApiDoc("A product as a list shows it")
data class ProductSummary(
    @ApiDoc("The product's id") val id: Long,
    @ApiDoc("The product's name") val name: String,
    @ApiDoc("What one unit costs now, in dollars") val price: Double,
) {
    companion object Codec : ActionCodec<ProductSummary> {
        override fun write(out: ExtensibleObjectOutput, value: ProductSummary) {
            out.beginObject()
            out.name("id").value(value.id)
            out.name("name").value(value.name)
            out.name("price").value(value.price)
            out.endObject()
        }

        override fun read(input: ExtensibleObjectInput): ProductSummary {
            val fields = CodecFields(input, "a product summary")
            return ProductSummary(fields.long("id"), fields.string("name"), fields.double("price"))
        }
    }
}

/** One product whole, for its own page. */
@ApiDoc("One product, with its description")
data class ProductDetails(
    @ApiDoc("The product's id") val id: Long,
    @ApiDoc("The product's name") val name: String,
    @ApiDoc("What one unit costs now, in dollars") val price: Double,
    @ApiDoc("The product's description; absent when it has none") val description: String?,
) {
    companion object Codec : ActionCodec<ProductDetails> {
        override fun write(out: ExtensibleObjectOutput, value: ProductDetails) {
            out.beginObject()
            out.name("id").value(value.id)
            out.name("name").value(value.name)
            out.name("price").value(value.price)
            if (value.description != null) out.name("description").value(value.description)
            out.endObject()
        }

        override fun read(input: ExtensibleObjectInput): ProductDetails {
            val fields = CodecFields(input, "a product")
            return ProductDetails(
                fields.long("id"),
                fields.string("name"),
                fields.double("price"),
                fields.stringOrNull("description"),
            )
        }
    }
}

/** What one product costs now. */
@ApiDoc("What one product costs now")
data class ProductPrice(
    @ApiDoc("The product's id") val productId: Long,
    @ApiDoc("What one unit costs, in dollars") val price: Double,
) {
    companion object Codec : ActionCodec<ProductPrice> {
        override fun write(out: ExtensibleObjectOutput, value: ProductPrice) {
            out.beginObject()
            out.name("productId").value(value.productId)
            out.name("price").value(value.price)
            out.endObject()
        }

        override fun read(input: ExtensibleObjectInput): ProductPrice {
            val fields = CodecFields(input, "a product price")
            return ProductPrice(fields.long("productId"), fields.double("price"))
        }
    }
}
