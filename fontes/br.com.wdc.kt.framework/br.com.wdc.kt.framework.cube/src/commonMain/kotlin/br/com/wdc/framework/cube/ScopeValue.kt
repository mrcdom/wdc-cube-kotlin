package br.com.wdc.framework.cube

import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput

/**
 * A value a [Scope] field can hold and send to a remote view: it writes itself as one JSON value (usually an
 * object). Plain strings, numbers, booleans, enums, lists and maps need nothing; a struct of the presentation
 * implements this, and is equal by value (a `data class`): a field ignores a value `==` to the one it holds, so the
 * same data loaded again is no change and does not go to a remote view again. Marked [ScopeStruct], its JSON is
 * generated.
 */
fun interface ScopeValue {
    fun writeJson(json: ExtensibleObjectOutput)

    companion object {
        /**
         * Writes [value] as a scope's field writes it: for a structure to write one of its own that is not plain — a
         * [Download], with its address where there is one, another structure, a day, a list of any. One that is no data
         * (a presenter, a scope) is refused. A value that leads back to itself through a structure's own writing is not
         * seen here: it never ends.
         */
        fun write(json: ExtensibleObjectOutput, value: Any?) = Scope.writeValue(json, value)
    }
}
