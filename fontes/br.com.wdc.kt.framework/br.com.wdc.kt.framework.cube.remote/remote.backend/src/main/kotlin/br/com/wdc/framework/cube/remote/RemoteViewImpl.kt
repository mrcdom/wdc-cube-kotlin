package br.com.wdc.framework.cube.remote

import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput
import br.com.wdc.framework.cube.Scope
import java.util.concurrent.atomic.AtomicBoolean

/**
 * What the remote backend draws a scope with: the client's view of it, known by an instance id ("<vid>:<n>", the vid
 * naming the client component that paints it). One class for every scope: what is particular to a screen is the
 * presenter's, not the view's. The client's events go to the actions the presenter bound with their
 * codes ([Scope.dispatch]), what the user typed to [Scope.sync], and the scope goes out as JSON with the ids of the
 * views of the scopes inside it.
 *
 * Writing a scope is drawing it, and that is where a scope that left is noticed: each view keeps the views each of its
 * fields referred to the last time it was written, and lets go of those it no longer refers to — with the views they
 * referred to in turn, unless another view still refers to them. Nothing else releases a view; the presenters do not
 * take part.
 *
 * The scope goes whole the first time, and after that as a patch of the fields changed since the view's previous
 * write ([Scope.write]); whole again when the client may have lost what it had ([resend]).
 */
open class RemoteViewImpl<S : Scope>(
    classId: String,
    protected val app: RemoteViewHost,
    val scope: S,
    instanceId: Int = app.nextInstanceId(),
) {

    val instanceId: String = "$classId:$instanceId"

    /** What the scope is told to call on a change: kept to take back only this one. */
    val updater: () -> Unit = { update() }

    /** The views this one referred to the last time each field was written, by field. */
    private var children: Map<String, Set<RemoteViewImpl<*>>> = emptyMap()

    /** Where the client has the scope: the tick ([Scope.stamp]) taken before the last write; `null`, the whole next. */
    private var writtenAt: Long? = null

    /**
     * The whole scope is owed ([resend]). A flag of its own, apart from [writtenAt]: an event may ask for it while an
     * action's progress is being written, and the write, ending, must not take the request back.
     */
    private val resendDue = AtomicBoolean(false)

    /** The views whose last writing referred to this one. */
    private val holders = HashSet<RemoteViewImpl<*>>()

    /** Whether this view was let go of ([release]). */
    var released: Boolean = false
        private set

    /** The scope changed: the client needs it again. */
    fun update() {
        if (!released) app.markDirty(this)
    }

    /**
     * Takes what the client sent before its events: the values of the scope's form fields that go with the next event
     * ([Scope.sync]).
     */
    suspend fun syncClientToServer(formData: Map<String, Any?>) {
        scope.sync(formData)
    }

    open suspend fun submit(eventCode: Int, eventQtde: Int, formData: Map<String, Any?>) {
        scope.dispatch(eventCode, formData)
    }

    /**
     * Writes the scope for the client — whole, or what changed since its last write; nothing, when nothing did (`false`).
     * The views it no longer refers to are released.
     */
    open fun writeScope(json: ExtensibleObjectOutput): Boolean {
        val at = Scope.stamp()
        val since = if (resendDue.getAndSet(false)) null else writtenAt
        val found = HashMap<String, MutableSet<RemoteViewImpl<*>>>()
        // a download goes by its address, never in the message
        val written = Scope.writingDownloads(app::downloadUrlOf) {
            scope.write(instanceId, json, since) { field, inner ->
                val child = app.viewOf(inner)
                child.holders += this
                found.getOrPut(field) { LinkedHashSet() } += child
                child.instanceId
            }
        } ?: return false
        writtenAt = at
        val before = children
        // the whole scope holds what it referred to now; a patch changes only what it wrote, and the fields it
        // referred to a view by (an override may not name them all)
        val now: MutableMap<String, Set<RemoteViewImpl<*>>> = if (written.whole) HashMap(found) else HashMap(before)
        if (!written.whole) {
            for (field in written.fields + found.keys) {
                val ofField = found[field]
                if (ofField == null) now.remove(field) else now[field] = ofField
            }
        }
        children = now
        val held = now.values.flatMapTo(HashSet()) { it }
        for (child in before.values.flatMapTo(HashSet()) { it }) {
            if (child !in held) child.dropHolder(this)
        }
        return true
    }

    /** The client may have lost what it had of this scope (a new connection, an answer that did not go): the whole next. */
    fun resend() {
        resendDue.set(true)
    }

    /**
     * The client's copy may differ from the scope (what it sent was not taken, and it shows what the user typed): the
     * whole scope goes again, as the host has it.
     */
    fun redraw() {
        resend()
        update()
    }

    /**
     * Lets go of this view: the scope no longer tells it of changes, the client is told to drop it, and so are the
     * views it referred to that no other view refers to.
     */
    fun release() {
        if (released) return
        released = true
        scope.clearUpdater(updater)
        app.forgetView(this)
        app.removeView(instanceId)
        val gone = children.values.flatMapTo(HashSet()) { it }
        children = emptyMap()
        for (child in gone) child.dropHolder(this)
    }

    private fun dropHolder(holder: RemoteViewImpl<*>) {
        holders -= holder
        if (holders.isEmpty()) release()
    }
}
