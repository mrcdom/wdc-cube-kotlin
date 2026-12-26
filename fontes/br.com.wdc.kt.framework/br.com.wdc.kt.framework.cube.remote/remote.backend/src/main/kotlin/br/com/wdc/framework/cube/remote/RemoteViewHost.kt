package br.com.wdc.framework.cube.remote

import br.com.wdc.framework.cube.Download
import br.com.wdc.framework.cube.Scope

/**
 * What a remote view needs from its session: the views of the scopes it holds, and telling the client what changed or
 * left. [RemoteApplicationSupport] is the one of a real session; tests can bring their own.
 */
interface RemoteViewHost {

    /** A new instance number, for the id of a new view. */
    fun nextInstanceId(): Int

    /**
     * The view that draws [scope] for the client, made the first time a scope that holds it is written: from then on,
     * a change in the scope sends it again.
     */
    fun viewOf(scope: Scope): RemoteViewImpl<*>

    /** The view was released: it no longer draws its scope, and it leaves the views to send. */
    fun forgetView(view: RemoteViewImpl<*>)

    /** The client is told to drop the view ([instanceId] goes out in `releasedViews`). */
    fun removeView(instanceId: String)

    /** The view's scope changed: the client needs it again. */
    fun markDirty(view: RemoteViewImpl<*>)

    /** The address, relative to the session's, of a download a scope offers; `null`: it goes with none. */
    fun downloadUrlOf(download: Download): String? = null
}
