package br.com.wdc.framework.cube

import br.com.wdc.framework.commons.lang.CoerceUtils

/**
 * One value an event reads from the form data a remote view sends with it: the name it goes by and how it converts.
 * The scope declares it with the event (`val onAddToCart = eventOf(2, FormParam.asInt("p.quantity"))`, [Scope.eventOf]).
 * A [ciphered] one (a password) comes ciphered with the key of the client's connection, and the application deciphers
 * it ([CubeApplication.decipherClientValue]): it is read only as the event's argument, never kept in the scope.
 */
class FormParam<T> private constructor(
    val name: String,
    /** Whether the client ciphers the value with the key of its connection ([ciphered]). */
    val ciphered: Boolean,
    private val decode: (app: CubeApplication?, value: Any?) -> T,
) {

    /**
     * The value of the field in the form data, converted; [app] deciphers a [ciphered] one.
     *
     * @throws ClientInputException if the value does not convert: the client sent what the action cannot take
     * @throws IllegalStateException if it is [ciphered] and no [app] is given: the server's mistake
     * @throws UnsupportedOperationException if it is [ciphered] and [app] takes no ciphered values: the server's too
     */
    fun read(formData: Map<String, Any?>, app: CubeApplication? = null): T {
        // the server's mistake, not the client's: a ciphered value read by a scope no application holds
        check(!ciphered || app != null) { "form value '$name' is ciphered, and no application deciphers it" }
        return try {
            decode(app, formData[name])
        } catch (e: ClientInputException) {
            throw e
        } catch (e: UnsupportedOperationException) {
            // an application that takes no ciphered values was sent one: the server's mistake; any other decoder's is
            // the client's, as every other failure of a conversion
            if (ciphered) throw e
            throw ClientInputException("form value '$name' does not convert: ${e.message}", e)
        } catch (e: Exception) {
            throw ClientInputException("form value '$name' does not convert: ${e.message}", e)
        }
    }

    companion object {
        fun asLong(name: String): FormParam<Long?> = of(name) { CoerceUtils.asLong(it) }
        fun asInt(name: String): FormParam<Int?> = of(name) { CoerceUtils.asInteger(it) }
        fun asString(name: String): FormParam<String?> = of(name) { CoerceUtils.asString(it) }

        /** A value with its own conversion. */
        fun <T> of(name: String, decode: (Any?) -> T): FormParam<T> = FormParam(name, false) { _, value -> decode(value) }

        /**
         * A text the client ciphers with the key of its connection (a password): the application deciphers it
         * ([CubeApplication.decipherClientValue]). One the client did not send does not convert either.
         */
        fun ciphered(name: String): FormParam<String> = FormParam(name, true) { app, value ->
            val text = CoerceUtils.asString(value) ?: throw ClientInputException("form value '$name' is ciphered and was not sent")
            app!!.decipherClientValue(text)
        }
    }
}
