package br.com.wdc.framework.cube

import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput

/**
 * The error a scope shows: its [code] and its [message] together, in one field, so that a presenter cannot set one
 * without the other nor clear one and leave the other. [M] is the application's own message: a [ScopeValue] (a catalog
 * key and its arguments, for example) or a plain string. It needs value equality (a data class, a string, or an
 * `equals` of its own), since that is how the field tells a change. No error is `null`: there is no code 0.
 *
 * ```kotlin
 * var error: ScopeError<Message>? by field(null)            // in the scope
 *
 * scope.error = ScopeError(3, Message.errorCartEmptyPurchase()) // in the presenter
 * scope.error = null
 * ```
 *
 * It is a field like any other: a change asks for the repaint, a failed navigation gives it back, a view that
 * consumes it while painting may clear it with [Scope.setSilently]. A remote view gets it as
 * `"error": {"code": 1, "message": …}`, the message written the way a scope writes any value; no error leaves the
 * field out.
 */
data class ScopeError<out M : Any>(val code: Int, val message: M) : ScopeValue {

    init {
        require(code != 0) { "An error has a code other than 0: no error is null" }
    }

    override fun writeJson(json: ExtensibleObjectOutput) {
        json.beginObject()
        json.name("code").value(code.toLong())
        json.name("message")
        Scope.writeValue(json, "error.message", message)
        json.endObject()
    }
}
