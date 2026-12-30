package br.com.wdc.store.api.session

import br.com.wdc.framework.api.ActionContract
import br.com.wdc.framework.api.ActionRequest
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.ApiReply
import br.com.wdc.framework.api.ApiTiming
import br.com.wdc.framework.api.CodecFields
import br.com.wdc.framework.api.HttpMethod
import br.com.wdc.framework.api.JsonCodec
import br.com.wdc.framework.api.answer
import br.com.wdc.framework.api.doc.ApiDoc
import br.com.wdc.framework.commons.serialization.ExtensibleObjectInput
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput

/**
 * The caller's key for signing the addresses of their web client: one per user, made on the first call and kept. The
 * web clients sign the addresses they put in the browser's history with it, and check them when they come back; it is
 * read after each sign-in or resume, as the session's own answer carries only who the user is.
 */
class IntentKeyQuery : ApiAction<IntentKeyQuery.Outcome> {
    override val contract get() = Contract

    data class Outcome(val key: IntentKey, val timing: ApiTiming)

    /** The key. */
    @ApiDoc("The key that signs the addresses of the caller's web client")
    data class IntentKey(@ApiDoc("The key, the same for the user from the first call on (Base64)") val key: String) {
        companion object Codec : JsonCodec<IntentKey> {
            override fun write(out: ExtensibleObjectOutput, value: IntentKey) {
                out.beginObject()
                out.name("key").value(value.key)
                out.endObject()
            }

            override fun read(input: ExtensibleObjectInput) = IntentKey(CodecFields(input, "an intent key").string("key"))
        }
    }

    override fun equals(other: Any?) = other is IntentKeyQuery

    override fun hashCode() = 0

    companion object Contract : ActionContract<IntentKeyQuery, IntentKey, Outcome>(
        HttpMethod.GET, "/session/intent-key", "session", "The caller's key for signing the addresses of their web client",
        answer = answer(IntentKey),
    ) {
        override fun write(request: ActionRequest, action: IntentKeyQuery) {}

        override fun read(request: ActionRequest) = IntentKeyQuery()

        override fun outcome(reply: ApiReply<IntentKey>) = Outcome(reply.body, reply.timing)
    }
}
