package br.com.wdc.store.api.product

import br.com.wdc.framework.api.ActionAnswer
import br.com.wdc.framework.api.ActionContract
import br.com.wdc.framework.api.ActionRequest
import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.ApiReply
import br.com.wdc.framework.api.ApiTiming
import br.com.wdc.framework.api.Codecs
import br.com.wdc.framework.api.HttpMethod
import br.com.wdc.framework.api.JsonCodec
import br.com.wdc.framework.api.ParamType
import br.com.wdc.framework.api.doc.ApiDoc
import br.com.wdc.framework.commons.serialization.ExtensibleObjectInput
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput
import br.com.wdc.framework.api.CodecFields
import kotlin.io.encoding.Base64
import kotlin.reflect.typeOf

/**
 * Replaces the image of a product. Only a user holding one of [ROLES] may: anyone else is refused with
 * `api.FORBIDDEN`, before anything is read. The image is judged by its bytes, never by a name or a type the client
 * gives: a PNG or a JPEG signature, and at most [MAX_IMAGE] bytes, or `product.INVALID_IMAGE`.
 *
 * It reports the [Step] the server reached while it carries the change out: a client that prefers a task over REST
 * (`Prefer: respond-async`) follows it under `/api/tasks`.
 */
class ProductImageUpdate(val productId: Long, val image: ByteArray) :
    ApiAction.Reporting<ProductImageUpdate.Outcome, ProductImageUpdate.Step> {
    override val contract get() = Contract

    data class Outcome(val timing: ApiTiming)

    /** The step the server reached: what it reports while it carries the change out. */
    @ApiDoc("The step the server reached")
    enum class Step {
        /** Checking that the image is a PNG or a JPEG within the size. */
        CHECKING,

        /** Saving it in the product. */
        SAVING,
        ;

        companion object {
            val Codec: JsonCodec<Step> = Codecs.enumOf(Step::valueOf)
        }
    }

    override fun equals(other: Any?): Boolean =
        other is ProductImageUpdate && other.productId == productId && other.image.contentEquals(image)

    override fun hashCode(): Int = 31 * productId.hashCode() + image.contentHashCode()

    override fun toString(): String = "ProductImageUpdate(productId=$productId, image=${image.size} bytes)"

    /** A product's new image. */
    @ApiDoc("A product's new image")
    class NewImage(
        @ApiDoc("A PNG or a JPEG of at most 2 MB (Base64)") val image: ByteArray,
    ) {
        companion object Codec : JsonCodec<NewImage> {
            override fun write(out: ExtensibleObjectOutput, value: NewImage) {
                out.beginObject()
                out.name("image").value(Base64.encode(value.image))
                out.endObject()
            }

            override fun read(input: ExtensibleObjectInput): NewImage = NewImage(CodecFields(input, "a new image").bytes("image"))
        }
    }

    companion object Contract : ActionContract<ProductImageUpdate, Unit, Outcome>(
        HttpMethod.PUT, "/products/{productId}/image", "product", "Replaces the image of a product (roles ADMIN or MANAGER)",
        answer = ActionAnswer.none(),
        errors = listOf(Api.Error.FORBIDDEN, ProductStructs.Error.NOT_FOUND, ProductStructs.Error.INVALID_IMAGE),
    ) {
        /** The roles that may change an image: a user holding any of them may. */
        val ROLES: Set<String> = setOf("ADMIN", "MANAGER")

        /** The largest image, in bytes. */
        const val MAX_IMAGE: Int = 2 * 1024 * 1024

        private val productId = path("productId", ParamType.LONG, "The product")
        private val newImage = body(NewImage, typeOf<NewImage>(), "The new image")

        init {
            reports(Step.Codec, typeOf<Step>(), "The step the server reached")
        }

        override fun write(request: ActionRequest, action: ProductImageUpdate) {
            request[productId] = action.productId
            request.body(newImage, NewImage(action.image))
        }

        override fun read(request: ActionRequest) = ProductImageUpdate(request[productId], request.body(newImage).image)

        override fun outcome(reply: ApiReply<Unit>) = Outcome(reply.timing)

        /** Whether [image] may be a product's: at most [MAX_IMAGE] bytes, and a PNG or a JPEG by its first bytes. */
        fun isValid(image: ByteArray): Boolean {
            if (image.size < 4 || image.size > MAX_IMAGE) return false
            val isPng = image[0] == 0x89.toByte() && image[1] == 'P'.code.toByte() && image[2] == 'N'.code.toByte() &&
                image[3] == 'G'.code.toByte()
            val isJpeg = image[0] == 0xFF.toByte() && image[1] == 0xD8.toByte() && image[2] == 0xFF.toByte()
            return isPng || isJpeg
        }
    }
}
