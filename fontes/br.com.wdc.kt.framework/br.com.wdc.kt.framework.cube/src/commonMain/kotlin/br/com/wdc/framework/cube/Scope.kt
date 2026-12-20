package br.com.wdc.framework.cube

import kotlin.concurrent.Volatile
import br.com.wdc.framework.commons.serialization.Externalizable
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.properties.PropertyDelegateProvider
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KMutableProperty0
import kotlin.reflect.KProperty

/**
 * What a presenter shows: the values its view paints, and the actions the view calls. The framework knows nothing
 * else of views: drawing a scope, and letting go of what drew it, is up to each rendering technology.
 *
 * Declare each field with [field]: assigning it a value different from the current one (`!=`, so lists compare by
 * content) is a change, and a change tells the updater ([setUpdater]) — so the presenter need not ask for a repaint.
 * Several changes in a row cost one repaint: the technology collects them and paints once per cycle.
 *
 * ```kotlin
 * class CartScope : Scope() {
 *     var items: List<CartItem> by field(emptyList())
 *     var total: Double by field(0.0)
 * }
 * ```
 *
 * **A value is kept as it was given:** a list, a set or a map is copied, unchangeable, when it is assigned — changing
 * the copy fails, and changing the collection it was made from does not reach the field. A change *inside* another
 * object already assigned (a field of a nested object) is not seen: assign a new value instead, or call [changed]. A
 * plain `var` (not declared with [field]) is not observed either.
 *
 * **What a navigation that fails gives back:** the fields it changed get their values back ([ScopeJournal]), except
 * a field declared with [keptField] (a notice to the user) and a value the view wrote since with [setSilently] (what
 * the user typed meanwhile).
 *
 * Changes made in `commitComputedState()` count too: the technology runs it before it picks the views to paint, so
 * they are painted in the same cycle.
 *
 * **Scopes inside scopes:** a scope held in a field (a presenter's below, a panel) or in a list declared with
 * [scopes] (the rows) is drawn by a view of its own. A scope leaves the screen when it leaves the field of its parent:
 * that change repaints the parent's view, and the technology lets go of the child's view there. The presenter only
 * takes the scope out of the field.
 *
 * **As JSON** ([write]), the fields go out in declaration order, after `"id"` (the view instance): `null` and blank
 * strings are left out; numbers and booleans always go; a [Scope] goes as `"<name>ViewId"` with the instance id of the
 * view that draws it (the `viewIdOf` the technology passes), and a list declared with [scopes] as `"<name>ViewIds"`;
 * lists, maps, enums, [ScopeValue] and [Externalizable] values are written as themselves. Plain `var`s (the actions)
 * never go. A field declared with `sent = false` never goes (a password the user types, for example). Override [write]
 * only for a shape these rules can't give.
 */
@OptIn(ExperimentalAtomicApi::class)
abstract class Scope {

    private val updater = AtomicReference<(() -> Unit)?>(null)

    private val fields = mutableListOf<Field<*>>()

    private val events = mutableMapOf<Int, suspend (Map<String, Any?>) -> Unit>()

    private var syncScope: ((Map<String, Any?>) -> Unit)? = null

    /**
     * Writes this scope as the JSON object of the view instance [instanceId]: see the rules above. [viewIdOf] gives the
     * instance id of the view of a scope held in a field (without it, such a field is left out).
     */
    open fun write(instanceId: String, json: ExtensibleObjectOutput, viewIdOf: ((Scope) -> String)? = null) {
        json.beginObject()
        json.name("id").value(instanceId)
        for (field in fields) {
            if (!field.sent) continue
            if (field.scopes) writeScopes(json, field.name, field.value as List<*>, viewIdOf)
            else writeField(json, field.name, field.value, viewIdOf)
        }
        json.endObject()
    }

    /** This scope as JSON, for the view instance [instanceId]. */
    fun toJson(instanceId: String, viewIdOf: ((Scope) -> String)? = null): String {
        val jsonOutput = JsonOutputFactory.createStringOutput()
        write(instanceId, jsonOutput.output, viewIdOf)
        return jsonOutput.resultString()
    }

    // :: Remote views

    /** Keeps the handler of an event code (the presenter binds it with `action(code) { … }`). */
    internal fun onEvent(eventCode: Int, handler: suspend (Map<String, Any?>) -> Unit) {
        check(eventCode !in events) { "${this::class.simpleName}: event code $eventCode is bound twice" }
        events[eventCode] = handler
    }

    /**
     * Runs the action bound to [eventCode], reading its values from [formData]. A code no action is bound to is the
     * client's mistake ([ClientInputException]).
     */
    suspend fun dispatch(eventCode: Int, formData: Map<String, Any?>) {
        val handler = events[eventCode]
            ?: throw ClientInputException("${this::class.simpleName}: no action for event code $eventCode")
        handler(formData)
    }

    /** What to copy into the scope from the form data a remote view sends before each event (what the user typed). */
    fun onSync(syncScope: (Map<String, Any?>) -> Unit) {
        this.syncScope = syncScope
    }

    /** Copies the form data a remote view sent into the scope ([onSync]). */
    fun sync(formData: Map<String, Any?>) {
        syncScope?.invoke(formData)
    }

    // :: Who is told of a change

    /**
     * Who is told when a field changes: what draws this scope. The technology installs it when it starts drawing the
     * scope and takes it back ([clearUpdater]) when it stops; `null` tells no one.
     */
    fun setUpdater(updater: (() -> Unit)?) {
        this.updater.store(updater)
    }

    /**
     * Takes the updater back, if it is still the one given (the same instance): what drew this scope no longer does.
     * A view that stopped drawing the scope does not take the updater of a view that started.
     */
    fun clearUpdater(updater: () -> Unit) {
        this.updater.compareAndSet(updater, null)
    }

    /** Asks for a repaint: for a change the fields cannot see, inside an object already assigned. */
    fun changed() {
        updater.load()?.invoke()
    }

    /**
     * An observed field, starting at [initial]. With [sent] `false`, the field stays out of the JSON a remote view
     * receives.
     */
    protected fun <T> field(initial: T, sent: Boolean = true): PropertyDelegateProvider<Scope, ReadWriteProperty<Scope, T>> =
        PropertyDelegateProvider { scope, property -> Field(scope, property.name, initial, sent).also { scope.fields += it } }

    /**
     * An observed field that a failed navigation leaves as it was set: what it holds is not part of the composition but
     * something said to the user — a notice, the count of notices. A navigation that fails after emitting a notice
     * leaves it shown, next to the failure.
     */
    protected fun <T> keptField(initial: T, sent: Boolean = true): PropertyDelegateProvider<Scope, ReadWriteProperty<Scope, T>> =
        PropertyDelegateProvider { scope, property ->
            Field(scope, property.name, initial, sent, kept = true).also { scope.fields += it }
        }

    /**
     * Sets [property], a field of this scope (looked up by name: pass a property of this scope), without asking for a repaint and outside any navigation's journal: for
     * what the view writes back as it goes — what the user types, mirrored at each key with no repaint — and for a
     * view that consumes a one-shot message while it paints. A navigation that fails meanwhile leaves the value
     * written here.
     *
     * ```kotlin
     * onValueChange = { userName = it; scope.setSilently(scope::userName, it) }
     * ```
     */
    fun <T> setSilently(property: KMutableProperty0<T>, value: T) {
        val field = fields.firstOrNull { it.name == property.name }
            ?: throw IllegalArgumentException("${this::class.simpleName}.${property.name} is not a field of this scope")
        require(!field.scopes && value !is Scope && field.value !is Scope) {
            "${this::class.simpleName}.${property.name} holds scopes: change it with an assignment, which the views follow"
        }
        @Suppress("UNCHECKED_CAST")
        (field as Field<T>).setSilently(value)
    }

    /**
     * An observed list of scopes (the rows of a list, each one a view of its own): goes out as `"<name>ViewIds"`,
     * empty included. Replace the list to change it; the presenter reuses the rows that stay, by identity, and a row
     * that leaves the list leaves the screen.
     */
    protected fun <S : Scope> scopes(): PropertyDelegateProvider<Scope, ReadWriteProperty<Scope, List<S>>> =
        PropertyDelegateProvider { scope, property ->
            Field<List<S>>(scope, property.name, emptyList(), sent = true, scopes = true).also { scope.fields += it }
        }

    // :: What a navigation that fails gives back

    /**
     * The application this scope belongs to: set when the presenter is made with it (when a navigation starts, for the application's own scope;
     * the navigation, for a presenter that implements [CubePresenter] itself), and passed on to every scope held in a
     * field of this one or in a list declared with [scopes], as it comes in — not to a scope inside a plain list, a map
     * or a value. While a navigation of that application runs, each field that changes
     * gives its first value to that navigation's journal ([ScopeJournal]), and a navigation that fails gives it back.
     */
    @Volatile
    private var app: CubeApplication? = null

    /** The fields a failed navigation gives back (all but the kept ones), by name, with their values: for a probe. */
    internal fun journaledFields(): List<Pair<String, Any?>> = fields.filterNot { it.kept }.map { it.name to it.value }

    /** Binds this scope, and every scope held in its fields, to [app]. */
    internal fun attachTo(app: CubeApplication) {
        if (this.app === app) return
        this.app = app
        for (field in fields) adopt(field.value, field.scopes)
    }

    /** A scope that comes into a field of a bound scope (a segment, a row) belongs to the same application. */
    private fun adopt(value: Any?, scopes: Boolean) {
        val app = app ?: return
        when {
            value is Scope -> value.attachTo(app)
            scopes && value is List<*> -> value.forEach { (it as? Scope)?.attachTo(app) }
        }
    }

    private class Field<T>(
        private val owner: Scope,
        val name: String,
        initial: T,
        val sent: Boolean,
        val scopes: Boolean = false,
        /** A failed navigation leaves it as it was set ([keptField]). */
        val kept: Boolean = false,
    ) : ReadWriteProperty<Scope, T>, ScopeJournal.Journaled {

        @Volatile
        var value: T = frozen(initial)
            private set

        override val current: Any? get() = value

        override fun getValue(thisRef: Scope, property: KProperty<*>): T = value

        override fun setValue(thisRef: Scope, property: KProperty<*>, value: T) {
            if (this.value == value) return
            val previous = this.value
            val next = frozen(value)
            if (!kept) owner.app?.navigation?.journal?.record(this, previous, next)
            this.value = next
            owner.adopt(next, scopes)
            owner.changed()
        }

        fun setSilently(value: T) {
            val next = frozen(value)
            this.value = next
            owner.adopt(next, scopes)
        }

        /** Gives the field a value it had; like a set, it asks for a repaint only when that differs from the current. */
        @Suppress("UNCHECKED_CAST")
        override fun restore(value: Any?) {
            if (this.value == value) return
            this.value = value as T
            owner.changed()
        }
    }

    internal companion object {

        fun writeScopes(json: ExtensibleObjectOutput, name: String, rows: List<*>, viewIdOf: ((Scope) -> String)?) {
            if (viewIdOf == null) return
            json.name(name + "ViewIds").beginArray()
            for (row in rows) json.value(viewIdOf(row as Scope))
            json.endArray()
        }

        fun writeField(json: ExtensibleObjectOutput, name: String, value: Any?, viewIdOf: ((Scope) -> String)?) {
            when {
                value == null -> {}
                value is String -> if (value.isNotBlank()) json.name(name).value(value)
                value is Scope -> if (viewIdOf != null) json.name(name + "ViewId").value(viewIdOf(value))
                else -> {
                    json.name(name)
                    writeValue(json, name, value)
                }
            }
        }

        fun writeValue(json: ExtensibleObjectOutput, name: String, value: Any?) {
            when (value) {
                null -> json.nullValue()
                is String -> json.value(value)
                is Boolean -> json.value(value)
                // fractions first: in Kotlin/JS every number also passes `is Short`/`is Byte`
                is Double -> json.value(value)
                is Float -> json.value(value.toDouble())
                is Int -> json.value(value.toLong())
                is Long -> json.value(value)
                is Short -> json.value(value.toLong())
                is Byte -> json.value(value.toLong())
                is Enum<*> -> json.value(value.name)
                is ScopeValue -> value.writeJson(json)
                is Externalizable -> value.writeExternal(json)
                is Iterable<*> -> {
                    json.beginArray()
                    for (item in value) writeValue(json, name, item)
                    json.endArray()
                }
                is Map<*, *> -> {
                    json.beginObject()
                    for ((key, item) in value) {
                        json.name(key.toString())
                        writeValue(json, name, item)
                    }
                    json.endObject()
                }
                else -> throw IllegalStateException(
                    "Scope field '$name': a ${value::class.simpleName} can't be written as JSON; make it a ScopeValue"
                )
            }
        }
    }
}
