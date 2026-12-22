package br.com.wdc.store.view.remote.react.kotlin.util

import br.com.wdc.framework.cube.remote.bridge.RemoteScope
import br.com.wdc.store.i18n.CatalogMessage
import br.com.wdc.store.i18n.Messages
import kotlinx.browser.window

/** The page's UI texts, in the browser's language (`navigator.language`; en-US when it is not one of the catalog's). */
val messages: Messages by lazy { Messages.of(window.navigator.language) }

/**
 * A message a presenter put in the scope field [name], in the page's language. The host sends it as
 * `{"key": "...", "args": {...}}`, an argument being a text or a message of its own; `null` when the field is absent
 * or has no key.
 */
fun RemoteScope.message(name: String): String? = obj(name)?.catalogMessage()?.let(messages::text)

private class WireMessage(override val key: String, override val args: Map<String, Any?>) : CatalogMessage

private fun RemoteScope.catalogMessage(): CatalogMessage? {
    val key = string("key") ?: return null
    val args = obj("args")
    val names = if (args == null) emptyArray() else js("Object").keys(this["args"]).unsafeCast<Array<String>>()
    return WireMessage(key, names.associateWith { args?.obj(it)?.catalogMessage() ?: args?.string(it) })
}

/** The error the scope shows, in the page's language: the host sends it as `"error": {"code": …, "message": …}`. */
fun RemoteScope.errorText(): String? = obj("error")?.message("message")
