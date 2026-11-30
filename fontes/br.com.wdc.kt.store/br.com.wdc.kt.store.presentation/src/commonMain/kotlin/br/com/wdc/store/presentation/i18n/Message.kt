package br.com.wdc.store.presentation.i18n

import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput
import br.com.wdc.framework.cube.ScopeValue

/**
 * A text a view shows, by its key in the catalog (`:store-i18n`, `MessageKeys`) and the values of its placeholders.
 * The presentation does not know the user's language: each view translates the message with its own `Messages`
 * (on the remote views, the browser does; the message goes as `{"key": …, "args": {…}}`).
 *
 * A message is made by its factory, generated from the catalog with a parameter per placeholder
 * (`Message.errorTooManySignInsSeconds(seconds)`, in `StoreMessageFactories.kt`): a missing or misspelled argument
 * does not compile.
 */
class Message internal constructor(val key: String, val args: Map<String, String> = emptyMap()) : ScopeValue {

    /** Where the generated factories live (`Message.cartTitle()`…). */
    companion object {}

    override fun writeJson(json: ExtensibleObjectOutput) {
        json.beginObject()
        json.name("key").value(key)
        json.name("args").beginObject()
        for ((name, value) in args) json.name(name).value(value)
        json.endObject()
        json.endObject()
    }

    override fun equals(other: Any?): Boolean = other is Message && other.key == key && other.args == args

    override fun hashCode(): Int = key.hashCode() * 31 + args.hashCode()

    override fun toString(): String = if (args.isEmpty()) key else "$key $args"
}
