package br.com.wdc.framework.cube.remote

import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput
import br.com.wdc.framework.cube.Event
import br.com.wdc.framework.cube.EventOf
import br.com.wdc.framework.cube.FormParam
import br.com.wdc.framework.cube.Scope
import br.com.wdc.framework.cube.ScopeValue

/**
 * The browser tab of the remote client: the page frame around the root view (the alert) and the client's own events
 * (start, history, keep-alive, the alert's OK). It belongs to the remote backend: the application's presenters know
 * nothing of it. Its view is the client's top one, instance 0 ([RemoteBrowserPresenter.BROWSER_VSID]).
 */
class BrowserScope : Scope() {

    companion object {
        /** The client component that paints this scope in a remote view: its id in the bridge protocol. */
        const val CLASS_ID = "7b32e816a191"
    }

    /** The alert on screen, or none. */
    var alertMessage: BrowserAlert? by prop(null)

    /** The application's root scope: goes out as "contentViewId". */
    var content: Scope? by prop(null)

    /** The alert on screen was dismissed. */
    val onAlertOk: Event = event(1)

    /** The client is still there: its keep-alive. */
    val onKeepAlive: Event = event(2)

    /** The page started, at an address. */
    val onStart: EventOf<String?> = eventOf(-1, FormParam.asString("p.path"))

    /** The browser's address changed (back, forward, a typed address). */
    val onHistoryChanged: EventOf<String?> = eventOf(-2, FormParam.asString("p.path"))
}

/** An alert of the browser tab: the client turns [id] and [args] into its text (-1 = unexpected error). */
class BrowserAlert(val id: Int, val args: List<String>) : ScopeValue {
    override fun writeJson(json: ExtensibleObjectOutput) {
        json.beginObject()
        json.name("id").value(id.toLong())
        json.name("args").beginArray()
        args.forEach { json.value(it) }
        json.endArray()
        json.endObject()
    }
}
