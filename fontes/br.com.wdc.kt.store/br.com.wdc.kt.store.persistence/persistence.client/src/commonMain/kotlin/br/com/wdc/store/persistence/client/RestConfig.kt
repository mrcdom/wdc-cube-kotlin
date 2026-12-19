package br.com.wdc.store.persistence.client

import br.com.wdc.framework.commons.serialization.ExtensibleObjectInput
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput
import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.domain.exception.InvalidRequestException

class RestConfig(val transport: HttpTransport) {

    /**
     * Create a JSON writer; call [block] to write, then the resulting JSON string is returned. A value JSON cannot hold
     * (NaN, half of a surrogate pair) is the request's fault, as the server would say: [InvalidRequestException].
     */
    inline fun toJson(block: (ExtensibleObjectOutput) -> Unit): String {
        val jso = JsonOutputFactory.createStringOutput()
        try {
            block(jso.output)
        } catch (e: IllegalArgumentException) {
            throw InvalidRequestException(e.message ?: "A value JSON cannot hold")
        }
        return jso.resultString()
    }

    /** Parse a JSON string into an [ExtensibleObjectInput]. */
    fun fromJson(json: String): ExtensibleObjectInput =
        JsonInputFactory.createStringInput(json).input

    suspend fun postJson(path: String, body: String): ExtensibleObjectInput =
        fromJson(transport.postJson(path, body))

    suspend fun postJsonNullable(path: String, body: String): ExtensibleObjectInput? {
        val json = transport.postJsonNullable(path, body) ?: return null
        return fromJson(json)
    }

    suspend fun postJsonPublic(path: String, body: String): ExtensibleObjectInput =
        fromJson(transport.postJsonPublic(path, body))

    suspend fun postJsonWithAuth(path: String, body: String, token: String): ExtensibleObjectInput =
        fromJson(transport.postJsonWithAuth(path, body, token))

    suspend fun getJsonPublic(path: String): ExtensibleObjectInput =
        fromJson(transport.getJsonPublic(path))

    suspend fun getBytes(path: String): ByteArray? =
        transport.getBytes(path)

    suspend fun putBytes(path: String, data: ByteArray): Boolean =
        transport.putBytes(path, data)
}
