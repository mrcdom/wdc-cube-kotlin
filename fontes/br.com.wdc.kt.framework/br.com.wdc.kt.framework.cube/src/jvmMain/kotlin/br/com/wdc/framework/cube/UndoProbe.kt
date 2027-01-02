package br.com.wdc.framework.cube

import java.lang.reflect.Field
import java.lang.reflect.Modifier
import java.util.IdentityHashMap
import java.util.TreeMap
import kotlin.reflect.KClass

/**
 * For tests: checks that every navigation of an application could be undone, so that a broken rule of the journal
 * shows on the normal path instead of only when a navigation fails (ADR 0040, 0042).
 *
 * Before each navigation asked from outside another one (not a redirect), the probe takes a picture of the state the
 * presenters hold, runs the navigation as a trial that fails at its last moment, before the commit, and takes the
 * picture again. Whatever the undo did not bring back is a difference: a private field a reused presenter changed in
 * `applyParameters`, a value changed in place inside a scope field, a timer stopped outside
 * [CubeApplication.afterCommit]. Then the navigation runs for real.
 *
 * The picture walks, from each live presenter and each of its children ([ChildPresenter]), its fields and what they
 * hold: scopes and their fields, collections, maps, arrays, and objects of the application's own classes, field by
 * field. It does not walk into the application,
 * another presenter, a thread, an atomic or a lock (a counter meant not to come back, such as the one that gives the
 * tokens of the loads), the classes of the JDK, Kotlin and kotlinx other than collections, nor what [stopAt] names
 * (a service a presenter holds in a field): those it compares by identity. A lambda is compared by where it was
 * written and by the identity of what it captured, so the same method reference made again is the same. A kept field
 * ([Scope.keptProp]) is left out: a failed navigation leaves it on purpose. A field that holds a released child counts
 * as one that holds none: the undo of a failed navigation releases the children it made, and their owner makes them
 * again.
 *
 * Each navigation runs twice, the trial included: what it does outside the scopes (a call to a server, a fault armed
 * to fire once) happens twice. The trial publishes no address, and leaves what the next one does to the history
 * ([CubeApplication.replaceHistoryEntry]) to the navigation that follows it. Use it with services that allow it. Not for production: it reads private fields by
 * reflection.
 */
class UndoProbe private constructor(private val app: CubeApplication) {

    private val stops = ArrayList<KClass<*>>()
    private val watched = LinkedHashMap<String, () -> Any?>()
    private val found = ArrayList<String>()

    /** How many navigations were tried. */
    var navigationsProbed: Int = 0
        private set

    /** What the undo of each navigation did not bring back, one line per difference. */
    val differences: List<String> get() = found.toList()

    private val hook = NavigationProbe { _, steps, intent -> probe(steps, intent) }

    /**
     * The trial alone, with no navigation after it: a navigation to [target] with [intent] runs whole, fails at its last
     * moment and is undone, and what did not come back is a [difference][differences]. For a test of what a failed
     * navigation leaves as it was. A navigation that fails by itself before that is undone as well, and is not told. In a
     * turn of the actions, as the navigation it stands for.
     */
    suspend fun beforeNavigation(target: CubePlace, intent: CubeIntent) = try {
        probe(target.path, intent)
    } finally {
        // no navigation follows to end what the trial began: whoever waits for the slot gives up here
        app.abandonTrial()
    }

    private suspend fun probe(steps: List<CubePlace>, intent: CubeIntent) {
        val ids = IdentityHashMap<Any, Int>()
        val before = picture(ids)
        app.tryAndUndo(steps, intent)
        navigationsProbed++
        compare(steps.last().name, before, picture(ids))
    }

    /** Compares the objects of these types by identity, without walking into them: services, clients, caches. */
    fun stopAt(vararg types: KClass<*>): UndoProbe = apply { stops += types }

    /** Also pictures what [root] gives: state of the application outside the presenters that a navigation changes. */
    fun watch(name: String, root: () -> Any?): UndoProbe = apply { watched[name] = root }

    /** Takes the probe off the application. */
    fun uninstall() {
        if (app.probe === hook) app.probe = null
    }

    /** @throws AssertionError listing what the undo did not bring back, when anything */
    fun assertUndoable() {
        if (found.isNotEmpty()) {
            throw AssertionError("A failed navigation would not come back exactly as it was:\n  " + found.joinToString("\n  "))
        }
    }

    private fun compare(target: String, before: Map<String, String>, after: Map<String, String>) {
        val paths = sortedSetOf<String>().apply { addAll(before.keys); addAll(after.keys) }
        var reported: String? = null
        for (path in paths) {
            if (reported != null && path.length > reported.length && path.startsWith(reported) &&
                path[reported.length] in ".[{"
            ) {
                continue // inside what was already reported as replaced
            }
            val was = before[path]
            val now = after[path]
            if (was != now) {
                reported = path
                found += "to $target: $path: ${was ?: "(absent)"} -> ${now ?: "(absent)"}"
            }
        }
    }

    // :: The picture

    private fun picture(ids: IdentityHashMap<Any, Int>): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val walked = IdentityHashMap<Any, Boolean>()
        val presenters = TreeMap(app.presenterMap)
        out["presenters"] = presenters.keys.toString()
        for ((id, presenter) in presenters) {
            pictureOf("${presenter::class.java.simpleName}($id)", presenter, out, walked, ids)
        }
        for ((name, root) in watched) walk(name, root(), out, walked, ids)
        return out
    }

    /** A presenter and what it holds, then each of its children ([ChildPresenter]) the same way. */
    private fun pictureOf(
        path: String,
        presenter: Any,
        out: MutableMap<String, String>,
        walked: IdentityHashMap<Any, Boolean>,
        ids: IdentityHashMap<Any, Int>,
    ) {
        out[path] = describe(presenter, ids)
        walked[presenter] = true
        walkFields(path, presenter, out, walked, ids)
        if (presenter is AbstractPresenter<*, *>) {
            presenter.children().forEachIndexed { i, child ->
                pictureOf("$path/${child::class.java.simpleName}[$i]", child, out, walked, ids)
            }
        }
    }

    private fun walk(
        path: String,
        value: Any?,
        out: MutableMap<String, String>,
        walked: IdentityHashMap<Any, Boolean>,
        ids: IdentityHashMap<Any, Int>,
    ) {
        // a released child is no child: its owner makes it again (ChildPresenter)
        val value = if (value is ChildPresenter<*, *, *> && value.isReleased) null else value
        if (value == null || isValue(value)) {
            out[path] = value.toString()
            return
        }
        out[path] = describe(value, ids)
        if (walked.put(value, true) != null || isStop(value)) return
        when {
            // what a presenter keeps for itself ([AbstractPresenter.state]): its value, not when it changed
            value is Scope.Field<*> -> walk("$path.value", value.value, out, walked, ids)
            value is Scope -> for ((name, held) in value.journaledFields()) walk("$path.$name", held, out, walked, ids)
            value is Collection<*> -> value.forEachIndexed { i, item -> walk("$path[$i]", item, out, walked, ids) }
            value is Map<*, *> -> for ((key, item) in value) {
                val name = if (key == null || isValue(key)) key.toString() else describe(key, ids)
                walk("$path{$name}", item, out, walked, ids)
            }
            value.javaClass.isArray -> for (i in 0 until java.lang.reflect.Array.getLength(value)) {
                walk("$path[$i]", java.lang.reflect.Array.get(value, i), out, walked, ids)
            }
            value is Function<*> -> captures(path, value, out, ids)
            !isLibrary(value.javaClass) -> walkFields(path, value, out, walked, ids)
        }
    }

    private fun walkFields(
        path: String,
        owner: Any,
        out: MutableMap<String, String>,
        walked: IdentityHashMap<Any, Boolean>,
        ids: IdentityHashMap<Any, Int>,
    ) {
        var type: Class<*>? = owner.javaClass
        while (type != null && type != Any::class.java && !isLibrary(type)) {
            for (field in type.declaredFields) {
                // an inner class's outer instance is not its state
                if (Modifier.isStatic(field.modifiers) || field.isSynthetic) continue
                walk("$path.${field.name}", read(field, owner), out, walked, ids)
            }
            type = type.superclass
        }
    }

    /**
     * What a lambda captured, by identity (or value): the same method reference made again captures the same
     * objects. They are not walked: a lambda often holds a service.
     */
    private fun captures(path: String, lambda: Any, out: MutableMap<String, String>, ids: IdentityHashMap<Any, Int>) {
        val captured = ArrayList<Pair<String, Any?>>()
        for (field in lambda.javaClass.declaredFields) {
            if (!Modifier.isStatic(field.modifiers)) captured += field.name to read(field, lambda)
        }
        if (lambda is kotlin.jvm.internal.CallableReference) captured += "receiver" to lambda.boundReceiver
        for ((name, value) in captured) {
            out["$path.$name"] = if (value == null || isValue(value)) value.toString() else describe(value, ids)
        }
    }

    /**
     * The object, by identity: its class and a number given the first time it is seen in this check. A lambda is
     * named by its class, one per place it was written; what it captured is compared field by field.
     */
    private fun describe(value: Any, ids: IdentityHashMap<Any, Int>): String {
        if (value is Function<*>) return "lambda ${value.javaClass.name}"
        val id = ids.getOrPut(value) { ids.size + 1 }
        return "${value.javaClass.simpleName}#$id"
    }

    private fun isStop(value: Any): Boolean {
        if (value is CubeApplication || value is PresenterBase || value is Thread) return true
        val name = value.javaClass.name
        if (name.startsWith("java.util.concurrent.atomic.") || name.startsWith("java.util.concurrent.locks.")) return true
        return stops.any { it.isInstance(value) }
    }

    init {
        app.probe = hook
    }

    companion object {

        /** Installs a probe on [app]: from now on, each navigation is first tried and undone. */
        fun install(app: CubeApplication): UndoProbe = UndoProbe(app)

        private fun read(field: Field, owner: Any): Any? = try {
            field.isAccessible = true
            field.get(owner)
        } catch (_: Exception) {
            "(unreadable)"
        }

        /** Compared by value: text, numbers (not the atomics, which are counters), and the like. */
        private fun isValue(value: Any): Boolean =
            value is CharSequence || value is Boolean || value is Char || value is Enum<*> || value is Class<*> ||
                value is KClass<*> || value is Int || value is Long || value is Short || value is Byte ||
                value is Double || value is Float || value is java.math.BigDecimal || value is java.math.BigInteger

        /** The JDK's, Kotlin's and kotlinx's own classes: not walked into. */
        private fun isLibrary(type: Class<*>): Boolean {
            val name = type.name
            return name.startsWith("java.") || name.startsWith("javax.") || name.startsWith("jdk.") ||
                name.startsWith("sun.") || name.startsWith("kotlin.") || name.startsWith("kotlinx.")
        }
    }
}
