package br.com.wdc.framework.cube

import br.com.wdc.framework.commons.lang.CoerceUtils

/**
 * How an action bound with an event code reads one of its values from the form data a remote view sends
 * (`actionOf(2, FormParam.long("p.productId")) { … }`).
 */
class FormParam<T>(val name: String, private val decode: (Any?) -> T) {

    /**
     * The value of the field in the form data, converted.
     *
     * @throws ClientInputException if the value does not convert: the client sent what the action cannot take
     */
    fun read(formData: Map<String, Any?>): T = try {
        decode(formData[name])
    } catch (e: ClientInputException) {
        throw e
    } catch (e: RuntimeException) {
        throw ClientInputException("form value '$name' does not convert: ${e.message}", e)
    }

    companion object {
        fun long(name: String): FormParam<Long?> = FormParam(name) { CoerceUtils.asLong(it) }
        fun int(name: String): FormParam<Int?> = FormParam(name) { CoerceUtils.asInteger(it) }
        fun string(name: String): FormParam<String?> = FormParam(name) { CoerceUtils.asString(it) }
    }
}
