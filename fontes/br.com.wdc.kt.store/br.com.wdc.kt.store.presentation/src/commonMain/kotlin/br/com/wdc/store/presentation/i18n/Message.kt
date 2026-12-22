package br.com.wdc.store.presentation.i18n

import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput
import br.com.wdc.framework.cube.ScopeValue
import br.com.wdc.store.i18n.CatalogMessage

/**
 * A text a view shows, by its key in the catalog (`:store-i18n`, `MessageKeys`) and the values of its placeholders.
 * The presentation does not know the user's language: each view translates the message with its own `Messages`
 * (on the remote views, the browser does; the message goes as `{"key": …, "args": {…}}`).
 *
 * A message is made by its factory, generated from the catalog with a parameter per placeholder, typed by it
 * (`Message.errorSigninTooManySeconds(seconds)`, in `StoreMessageFactories.kt`): a missing or misspelled argument, or
 * one of another type, does not compile. An argument is a [String] (a number, a date and a date-time as
 * `MessageArgs` writes them, formatted by the view in the user's language) or a message of its own, which travels
 * nested (`{"key": …, "args": {…}}`).
 */
class Message internal constructor(override val key: String, override val args: Map<String, Any> = emptyMap()) :
    ScopeValue, CatalogMessage {

    /** Where the generated factories live (`Message.cartTitle()`…). */
    companion object {}

    override fun writeJson(json: ExtensibleObjectOutput) {
        json.beginObject()
        json.name("key").value(key)
        json.name("args").beginObject()
        for ((name, value) in args) {
            json.name(name)
            if (value is Message) value.writeJson(json) else json.value(value.toString())
        }
        json.endObject()
        json.endObject()
    }

    override fun equals(other: Any?): Boolean = other is Message && other.key == key && other.args == args

    override fun hashCode(): Int = key.hashCode() * 31 + args.hashCode()

    override fun toString(): String = if (args.isEmpty()) key else "$key $args"
}
