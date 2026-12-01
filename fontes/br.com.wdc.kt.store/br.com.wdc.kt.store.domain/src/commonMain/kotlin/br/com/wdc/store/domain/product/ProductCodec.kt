package br.com.wdc.store.domain.product

import br.com.wdc.framework.commons.serialization.ExtensibleObjectInput
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput
import br.com.wdc.framework.commons.serialization.InputCoerceUtils
import br.com.wdc.framework.commons.serialization.SerializationToken
import br.com.wdc.framework.domain.codec.EntityGraph
import br.com.wdc.framework.domain.codec.ModelCodec
import br.com.wdc.framework.domain.criteria.CriterionCodec
import br.com.wdc.framework.domain.projection.ProjectionValues
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * How [Product] and [ProductCriteria] travel — the same codec on client and server.
 *
 * The image travels in Base64, when the entity carries it (a projection asks for it, or it is being written) — so the
 * same query and the same write answer the same in-process and through REST. It also has its own endpoint, the one
 * the views read it from.
 */
class ProductCodec : ModelCodec<Product, ProductCriteria> {

    override fun writeEntity(out: ExtensibleObjectOutput, entity: Product, graph: EntityGraph) {
        out.beginObject()
        entity.id?.let { out.name("id").value(it) }
        if (graph.track(entity)) {
            entity.name?.let { out.name("name").value(it) }
            entity.price?.let { out.name("price").value(it) }
            entity.description?.let { out.name("description").value(it) }
            entity.image?.let { out.name("image").value(it) }
        }
        out.endObject()
    }

    override fun writeEntityProjected(out: ExtensibleObjectOutput, entity: Product, projection: Product) {
        out.beginObject()
        entity.id?.let { out.name("id").value(it) }
        if (projection.name != null) {
            out.name("name")
            entity.name?.let { out.value(it) } ?: out.nullValue()
        }
        if (projection.price != null) {
            out.name("price")
            entity.price?.let { out.value(it) } ?: out.nullValue()
        }
        if (projection.description != null) {
            out.name("description")
            entity.description?.let { out.value(it) } ?: out.nullValue()
        }
        if (projection.image != null) {
            out.name("image")
            entity.image?.let { out.value(it) } ?: out.nullValue()
        }
        out.endObject()
    }

    override fun computeProjection(newEntity: Product, oldEntity: Product): Product {
        val pv = ProjectionValues
        val projection = Product()
        if (newEntity.name != oldEntity.name) projection.name = pv.str
        if (newEntity.price != oldEntity.price) projection.price = pv.f64
        if (newEntity.description != oldEntity.description) projection.description = pv.str
        if (!newEntity.image.contentEquals(oldEntity.image)) projection.image = pv.bin
        return projection
    }

    override fun readEntity(input: ExtensibleObjectInput): Product {
        val product = Product()
        input.beginObject()
        while (input.hasNext()) {
            when (input.nextName()) {
                "id" -> product.id = InputCoerceUtils.asLong(input)
                "name" -> product.name = InputCoerceUtils.asString(input)
                "price" -> product.price = InputCoerceUtils.asDouble(input)
                "description" -> product.description = InputCoerceUtils.asString(input)
                "image" -> product.image = readImage(input)
                else -> input.skipValue()
            }
        }
        input.endObject()
        return product
    }

    override fun readEntityForUpdate(input: ExtensibleObjectInput): ModelCodec.UpdateData<Product> {
        val pv = ProjectionValues
        val entity = Product()
        val projection = Product()
        input.beginObject()
        while (input.hasNext()) {
            when (input.nextName()) {
                "id" -> { entity.id = InputCoerceUtils.asLong(input); projection.id = pv.i64 }
                "name" -> { entity.name = InputCoerceUtils.asString(input); projection.name = pv.str }
                "price" -> { entity.price = InputCoerceUtils.asDouble(input); projection.price = pv.f64 }
                "description" -> { entity.description = InputCoerceUtils.asString(input); projection.description = pv.str }
                "image" -> { entity.image = readImage(input); projection.image = pv.bin }
                else -> input.skipValue()
            }
        }
        input.endObject()
        return ModelCodec.UpdateData(entity, projection)
    }

    /** The image from its Base64; what is not Base64 is a malformed request ([IllegalArgumentException]). */
    @OptIn(ExperimentalEncodingApi::class)
    private fun readImage(input: ExtensibleObjectInput): ByteArray? {
        if (input.peek() == SerializationToken.NULL) return input.nextNull()
        return Base64.decode(input.nextString())
    }

    override fun writeCriteriaFields(out: ExtensibleObjectOutput, criteria: ProductCriteria) {
        CriterionCodec.refuseAnyOf(criteria)
        CriterionCodec.write(out, "productId", criteria.productId, CriterionCodec.LONG_OUT)
        CriterionCodec.write(out, "name", criteria.name, CriterionCodec.STRING_OUT)
        CriterionCodec.write(out, "price", criteria.price, CriterionCodec.DOUBLE_OUT)
        CriterionCodec.write(out, "description", criteria.description, CriterionCodec.STRING_OUT)
        criteria.orderBy?.let { out.name("orderBy").value(it.name) }
    }

    override fun readCriteriaField(input: ExtensibleObjectInput, fieldName: String, criteria: ProductCriteria): Boolean {
        when (fieldName) {
            "productId" -> CriterionCodec.read(input, criteria.productId, CriterionCodec.LONG_IN)
            "name" -> CriterionCodec.read(input, criteria.name, CriterionCodec.STRING_IN)
            "price" -> CriterionCodec.read(input, criteria.price, CriterionCodec.DOUBLE_IN)
            "description" -> CriterionCodec.read(input, criteria.description, CriterionCodec.STRING_IN)
            "orderBy" -> CriterionCodec.readOrderBy(input, ProductCriteria.OrderBy.entries)?.let { criteria.withOrderBy(it) }
            CriterionCodec.ANY_OF -> throw CriterionCodec.anyOfDoesNotTravel()
            else -> return false
        }
        return true
    }

    override fun getProjection(criteria: ProductCriteria): Product? = criteria.projection

    override fun setGeneratedId(entity: Product, id: Long) {
        entity.id = id
    }
}
