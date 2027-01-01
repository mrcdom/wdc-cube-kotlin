package br.com.wdc.framework.cube

import br.com.wdc.framework.commons.concurrent.ThreadLocalRef
import br.com.wdc.framework.commons.lang.IsoText
import br.com.wdc.framework.commons.lang.SortTerm
import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput
import br.com.wdc.framework.commons.serialization.Externalizable
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.decrementAndFetch
import kotlin.concurrent.atomics.incrementAndFetch
import kotlin.properties.PropertyDelegateProvider
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KMutableProperty0
import kotlin.reflect.KProperty
import kotlin.reflect.KProperty0
import kotlinx.coroutines.CancellationException
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime

/**
 * What a presenter shows: the values its view paints, and the actions the view calls. The framework knows nothing
 * else of views: drawing a scope, and letting go of what drew it, is up to each rendering technology.
 *
 * Declare each field with [prop]: assigning it a value different from the current one (`!=`, so lists compare by
 * content) is a change, and a change tells the updater ([setUpdater]) — so the presenter need not ask for a repaint.
 * Several changes in a row cost one repaint: the technology collects them and paints once per cycle.
 *
 * ```kotlin
 * data class Line(val name: String, val price: Double) : ScopeValue { … }
 *
 * class OrderScope : Scope() {
 *     var lines: List<Line> by prop(emptyList())
 *     var total: Double by prop(0.0)
 * }
 * ```
 *
 * **A value is kept as it was given:** a list, a set or a map is copied, unchangeable, when it is assigned — changing
 * the copy fails, and changing the collection it was made from does not reach the field. A change *inside* another
 * object already assigned (a field of a nested object) is not seen: assign a new value instead, or call [touch] for
 * that field. A plain `var` (not declared with [prop]) is not observed either. A struct a field holds should be equal
 * by value (a `data class`): a value `==` to the one held is no change, so a struct equal only to itself makes every
 * load of the same data a change.
 *
 * **What a navigation that fails gives back:** the fields it changed get their values back ([ScopeJournal]), except
 * a field declared with [keptProp] (a notice to the user) and a value the view wrote since with [setSilently] (what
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
 * **As JSON** ([write]), the fields go out in declaration order, after `"#"` (the view instance): `null` and blank
 * strings are left out; numbers and booleans always go; a [Scope] goes as `"<name>ViewId"` with the instance id of the
 * view that draws it (the `viewIdOf` the technology passes), and a list declared with [scopes] as `"<name>ViewIds"`;
 * lists, maps, enums, [ScopeValue] and [Externalizable] values are written as themselves; a day, a moment of a day and
 * a time of day as one ISO text each, the seconds always written ([IsoText]: `2026-12-29`, `2026-12-29T09:30:00`,
 * `09:30:00`). The events and plain `var`s
 * never go. Every field goes: what a presenter keeps for itself is a field of the presenter, not of its scope
 * ([AbstractPresenter.state]), and a secret the user types is not a field at all but an argument of an event
 * ([FormParam.ciphered]). A field that holds what is no data (a presenter, the application, a scope inside a value), or
 * a collection that leads back to itself, fails naming the field (`"CustomerScope.tabs"`). Override [write] only for a
 * shape these rules can't give.
 *
 * **A patch of what changed:** each change of a field takes a tick of a clock shared by every scope ([stamp]). A remote
 * view that already sent the scope writes, the next time, only the fields changed after its previous write
 * (`since`), marked `"~": true`. A field the whole scope would leave out goes as `null` there, under the name it
 * would use. A change no field sees ([changed]) sends the whole scope again. The write may run on another thread
 * than the one that changes the fields: no change is missed while one thread at a time changes a field (the
 * application's actions run one at a time). Two threads changing the same field at once may leave the last value
 * with the older tick, and that value may not go.
 */
@OptIn(ExperimentalAtomicApi::class)
abstract class Scope {

    private val updater = AtomicReference<(() -> Unit)?>(null)

    private val fields = mutableListOf<Field<*>>()

    private val events = mutableMapOf<Int, ScopeEvent>()

    /** The tick of the last change no field saw ([changed]): a view that wrote before it writes the whole scope again. */
    @Volatile
    private var changedWholeAt: Long = 0L

    /**
     * Writes this scope as the JSON object of the view instance [instanceId]: see the rules above. [viewIdOf] gives the
     * instance id of the view of a scope held in a field (without it, such a field is left out).
     */
    fun write(instanceId: String, json: ExtensibleObjectOutput, viewIdOf: ((Scope) -> String)? = null) {
        write(instanceId, json, since = null, viewIdOf = viewIdOf?.let { of -> { _: String, scope: Scope -> of(scope) } })
    }

    /**
     * Writes this scope for a view whose client has it as it was at the tick [since] ([stamp]): whole when [since] is
     * `null`, or when a change no field saw came after it ([changed]); otherwise as a patch of the fields changed
     * after it, after `"#"` and `"~": true` — or nothing at all, when none did (`null`). [viewIdOf] gives the
     * instance id of the view of a scope held in a field, with the field's name. Says what it wrote. Override it only
     * for a shape the rules above can't give; an override that always writes the whole scope, with no `"~"`, is right,
     * as long as it says so ([Written.whole]).
     */
    open fun write(
        instanceId: String,
        json: ExtensibleObjectOutput,
        since: Long?,
        viewIdOf: ((field: String, scope: Scope) -> String)?,
    ): Written? {
        val whole = since == null || changedWholeAt > since
        val toWrite = if (whole) fields else fields.filter { it.changedAt > since }
        if (!whole && toWrite.isEmpty()) return null
        json.beginObject()
        json.name("#").value(instanceId)
        if (!whole) json.name("~").value(true)
        for (field in toWrite) {
            val ofField = viewIdOf?.let { of -> { scope: Scope -> of(field.name, scope) } }
            when {
                field.scopes -> writeScopes(json, field.name, field.value as List<*>, ofField)
                whole -> writeField(json, field, field.value, ofField)
                else -> writePatchField(json, field, ofField)
            }
        }
        json.endObject()
        return Written(whole, toWrite.mapTo(LinkedHashSet()) { it.name })
    }

    /** What [write] wrote: the whole scope, or a patch of [fields]. */
    class Written(val whole: Boolean, val fields: Set<String>)

    /**
     * A field in a patch: as in the whole scope, or `null` under the name it would use where the whole leaves it out. A
     * field that ever held a scope may change kind: the one of its two names (`<name>`, `<name>ViewId`) the whole scope
     * would not have goes as `null`, so the client drops what the field held before.
     */
    private fun writePatchField(json: ExtensibleObjectOutput, field: Field<*>, viewIdOf: ((Scope) -> String)?) {
        val value = field.value
        val asView = value is Scope && viewIdOf != null
        val leftOut = value == null || value is String && value.isBlank() || value is Scope && viewIdOf == null
        if (!leftOut) writeField(json, field, value, viewIdOf)
        if (field.heldScope) {
            if (!asView) json.name(field.name + "ViewId").nullValue()
            if (asView || leftOut) json.name(field.name).nullValue()
        } else if (leftOut) {
            json.name(field.name).nullValue()
        }
    }

    private fun writeField(json: ExtensibleObjectOutput, field: Field<*>, value: Any?, viewIdOf: ((Scope) -> String)?) {
        val name = field.name
        when {
            value == null -> {}
            value is String -> if (value.isNotBlank()) json.name(name).value(value)
            value is Scope -> if (viewIdOf != null) json.name(name + "ViewId").value(viewIdOf(value))
            else -> {
                json.name(name)
                try {
                    writeValue(json, value)
                } catch (failed: RuntimeException) {
                    throw IllegalStateException("${nameOf(field)} cannot be written: ${failed.message}", failed)
                }
            }
        }
    }

    /** This scope as JSON, for the view instance [instanceId]. */
    fun toJson(instanceId: String, viewIdOf: ((Scope) -> String)? = null): String {
        val jsonOutput = JsonOutputFactory.createStringOutput()
        write(instanceId, jsonOutput.output, viewIdOf)
        return jsonOutput.resultString()
    }

    // :: Remote views

    /**
     * Declares an event with no values, with its code: `val onBuy = event(1)` ([ScopeEvent]). A [silent] one is fired
     * by a remote view without the user ([ScopeEvent.silent]).
     */
    protected fun event(code: Int, silent: Boolean = false): Event = declare(Event(this, code, silent))

    /** Declares an event with one value read from the form data: `val onOpen = eventOf(1, FormParam.asLong("p.id"))`. */
    protected fun <T> eventOf(code: Int, param: FormParam<T>, silent: Boolean = false): EventOf<T> =
        declare(EventOf(this, code, param, silent))

    /** Declares an event with two values read from the form data. */
    protected fun <T, U> eventOf2(code: Int, first: FormParam<T>, second: FormParam<U>, silent: Boolean = false): EventOf2<T, U> =
        declare(EventOf2(this, code, first, second, silent))

    /** Declares an event with three values read from the form data. */
    protected fun <T, U, V> eventOf3(
        code: Int,
        first: FormParam<T>,
        second: FormParam<U>,
        third: FormParam<V>,
        silent: Boolean = false,
    ): EventOf3<T, U, V> = declare(EventOf3(this, code, first, second, third, silent))

    /** The events this scope declares, in the order they were declared: for the JVM tools that describe a scope. */
    internal fun declaredEvents(): List<ScopeEvent> = events.values.toList()

    /**
     * The fields this scope declares, in declaration order, each with its name and whether it is a list declared with
     * [scopes]: what a remote view gets of it, for the JVM tools that describe a scope. What a presenter keeps for
     * itself ([AbstractPresenter.state]) is not here.
     */
    internal fun declaredProps(): List<Pair<String, Boolean>> = fields.map { it.name to it.scopes }

    /**
     * [field], for a message: the scope and the field's name, `CartScope.rows`, or the presenter and the name of what
     * it keeps for itself, `CustomerPresenter.tabs`.
     */
    internal fun nameOf(field: Field<*>): String {
        val of: Any = holder?.takeIf { field.state } ?: this
        return "${of::class.simpleName}.${field.name}"
    }

    private fun <E : ScopeEvent> declare(event: E): E {
        check(event.code !in events) { "${this::class.simpleName}: event code ${event.code} is declared twice" }
        if (event !is FieldEvent<*>) {
            val fieldNames = fields.filter { it.param != null }.map { it.name }
            val taken = event.formParams.firstOrNull { it.name in fieldNames }
            check(taken == null) {
                "${this::class.simpleName}: the value ${taken?.name} of event ${event.code} is a form field"
            }
        }
        events[event.code] = event
        return event
    }

    /**
     * Runs the event of [eventCode], reading its values from [formData]. A code the scope does not declare, or one no
     * presenter bound, is the client's mistake ([ClientInputException]).
     */
    suspend fun dispatch(eventCode: Int, formData: Map<String, Any?>) {
        val event = events[eventCode]
            ?: throw ClientInputException("${this::class.simpleName}: event code $eventCode is not declared")
        event.dispatch(formData)
    }

    /**
     * Takes from the form data a remote view sends before its events the values of the fields that go with the next
     * event ([field]): each one the form data holds is [input], as the user typed it. A live field ([liveField]) goes
     * as its own event and is not read here. Every value is checked before any is taken: a name that is neither a
     * field of the form nor a value one of the scope's events reads, or a value that does not convert, is the client's
     * mistake ([ClientInputException]), and none of the form data is taken.
     */
    suspend fun sync(formData: Map<String, Any?>) {
        if (formData.isEmpty()) return
        for (name in formData.keys) {
            if (name !in formNames) {
                throw ClientInputException(
                    "${this::class.simpleName}: form value '$name' is no field of the form, nor a value of an event"
                )
            }
        }
        val typed = fields.filter { it.param != null && !it.live && it.name in formData }.map { it.typedIn(formData) }
        for (input in typed) input()
    }

    /** The names a remote view's form data may hold: the form's fields, and the values the events read. */
    private val formNames: Set<String> by lazy {
        fields.filter { it.param != null }.mapTo(HashSet()) { it.name } +
            events.values.flatMap { event -> event.formParams.map { it.name } }
    }

    // :: The fields of a form

    /**
     * A field of a form that goes with the page's next event:
     * `var street: String? by field(FormParam.asString("street"), "")`. The view keeps what the user types, and it goes
     * in the form data of the page's next event, of any of its views, with no message of its own; the host takes it
     * before it runs that event ([sync]). For what matters only when the form is used (a save). Its form data name
     * ([FormParam.name]) is the property's own name. A ciphered one ([FormParam.ciphered], a password) is no field: the
     * field's value is part of its scope, which goes to the client whole the first time and after a reconnection, so a
     * secret goes as the value of the event that uses it. A field holds a text, a number, a boolean, an enum, a day, a
     * moment or a time ([FormParam.asDate]): the files the user chose and a list's order are an event's values, and a
     * field refuses them.
     *
     * Read and set as any [prop]. What the user typed is held without a repaint (the view shows it already) and outside
     * any navigation's journal; what the presenter sets afterwards (a value normalized as it was typed) goes out as any
     * change, and a value equal to what the user typed does not go out. The presenter reacts to it only where it has
     * something to do (in an [AbstractPresenter], `scope.onInput(scope::street) { … }`); a local view writes it with
     * [input].
     */
    protected fun <T> field(
        param: FormParam<T>,
        initial: T,
    ): PropertyDelegateProvider<Scope, ReadWriteProperty<Scope, T>> = formField(param, initial, code = null)

    /**
     * A field of a form that goes at once, as an event its view fires without the user, with [code] and the value:
     * `var postalCode: String? by liveField(5, FormParam.asString("postalCode"), "")`. On the wire it is a silent event
     * ([ScopeEvent.silent]): the page does not show itself busy, and the code is unique in the scope, as any event's.
     * For what the presenter follows as it is typed (a lookup, a total, a Save to enable). Otherwise as [field].
     */
    protected fun <T> liveField(
        code: Int,
        param: FormParam<T>,
        initial: T,
    ): PropertyDelegateProvider<Scope, ReadWriteProperty<Scope, T>> = formField(param, initial, code)

    private fun <T> formField(
        param: FormParam<T>,
        initial: T,
        code: Int?,
    ): PropertyDelegateProvider<Scope, ReadWriteProperty<Scope, T>> = PropertyDelegateProvider { scope, property ->
        val name = "${scope::class.simpleName}.${property.name}"
        // the form data and the view's state hold it under one name; "p." names an event's value
        require(param.name == property.name) {
            "$name: a form field goes in the form data under its own name, ${property.name}, not ${param.name}"
        }
        require(!param.ciphered) {
            "$name: a ciphered value is no field: it goes back whole with its scope; a secret is an event's value"
        }
        require(param.fitsAField) {
            "$name: a form field holds a text, a number, a boolean, an enum, a day, a moment or a time"
        }
        require(scope.events.values.none { event -> event.formParams.any { it.name == param.name } }) {
            "$name: an event already reads a value named ${param.name}"
        }
        val field = Field(scope, property.name, initial, param = param, liveCode = code)
        scope.register(field)
        if (code != null) scope.declare(FieldEvent(scope, code, param) { field.input(it) })
        field
    }

    /**
     * What the user typed in [property], a form field of this scope ([field], [liveField]), as a local view writes it
     * (one that runs beside its presenter): in a turn of the application's actions, the value is held without a
     * repaint and, when it changed, the presenter's reaction runs, as an action of its own. A remote view writes it
     * through its generated emitter.
     *
     * Since nothing is repainted, and the write waits for its turn, a local view keeps its own text for the field, as
     * with [setSilently], and draws from it; it takes the scope's value again when the presenter changes it:
     *
     * ```kotlin
     * onValueChange = { street = it; launch { scope.input(scope::street, it) } } // street: the view's own text
     * ```
     *
     * @throws IllegalArgumentException if [property] is no form field of this scope
     */
    suspend fun <T> input(property: KMutableProperty0<T>, value: T) {
        @Suppress("UNCHECKED_CAST")
        (formFieldOf(property) as Field<T>).input(value)
    }

    /**
     * Binds [reaction] to [property], a form field of this scope, once; answers what lets go of it. The presenter's
     * guard wraps it ([AbstractPresenter]).
     */
    internal fun <T> bindInput(property: KMutableProperty0<T>, reaction: suspend (T) -> Unit): () -> Unit {
        @Suppress("UNCHECKED_CAST")
        val field = formFieldOf(property) as Field<T>
        check(field.reaction == null) { "${this::class.simpleName}.${property.name}: a reaction is bound already" }
        field.reaction = reaction
        return { if (field.reaction === reaction) field.reaction = null }
    }

    private fun formFieldOf(property: KProperty0<*>): Field<*> {
        val field = fieldOf(property)
        require(field.param != null) {
            "${this::class.simpleName}.${property.name} is no form field: declare it with field() or liveField()"
        }
        return field
    }

    /**
     * The mark of [field], a form field this scope declares before it: what is wrong with the field's value, `null` for
     * nothing, declared next to it: `var cardError: Message? by markOf(::card)`. Its type is the mark's own, per
     * field (the application's message, a text). It is a prop as any other: it goes to the view under its own name,
     * the field's followed by `Error`, and the generated contract documents it as the field's mark. A presenter sets
     * it, or has [FormChecks] set it from the field's checks.
     *
     * The link is checked as the scope is made: the mark is named `<field>Error`, [field] is a form field ([field],
     * [liveField]) of this same scope, declared before the mark, and a field has one mark.
     */
    protected fun <M> markOf(field: KProperty0<*>): PropertyDelegateProvider<Scope, ReadWriteProperty<Scope, M?>> =
        PropertyDelegateProvider { scope, property ->
            val name = "${scope::class.simpleName}.${property.name}"
            val marked = try {
                scope.formFieldOf(field)
            } catch (e: IllegalArgumentException) {
                throw IllegalArgumentException("$name marks no form field declared before it: ${e.message}", e)
            }
            require(marked.mark == null) { "$name: ${marked.name} has a mark already, ${marked.mark?.name}" }
            require(property.name == marked.name + "Error") {
                "$name: the mark of ${marked.name} is named after it, ${marked.name}Error"
            }
            Field<M?>(scope, property.name, null, marks = marked.name).also {
                marked.mark = it
                scope.register(it)
            }
        }

    /**
     * Checks that [mark] is the mark this scope declares for [field] ([markOf]), for [FormChecks].
     *
     * @throws IllegalArgumentException if [field] is no form field of this scope, it has no mark, or [mark] is not it
     */
    internal fun requireMark(field: KProperty0<*>, mark: KProperty0<*>) {
        val where = this::class.simpleName
        val marked = formFieldOf(field)
        val declared = marked.mark ?: throw IllegalArgumentException(
            "$where.${field.name} has no mark: declare it next to the field, " +
                "var ${field.name}Error by markOf(::${field.name})",
        )
        require(fieldOf(mark) === declared) {
            "$where.${mark.name} is not the mark of ${field.name}: ${declared.name} is"
        }
    }

    /**
     * Runs [next] after the reaction to [property], a form field of this scope, in the same turn, each time an input
     * changes its value ([FormChecks]); answers what takes it away.
     */
    internal fun afterInput(property: KMutableProperty0<*>, next: suspend () -> Unit): () -> Unit {
        val field = formFieldOf(property)
        field.afterInput += next
        return { field.afterInput -= next }
    }

    /**
     * What the presenter of this scope keeps for itself ([AbstractPresenter.state], [FormChecks]'s states), undone with
     * this scope's fields and none of them: it goes to no client and a change to it draws nothing.
     */
    internal fun <T> state(name: String, initial: T): Field<T> =
        Field(this, name, initial, state = true).also { adopt(it.value, scopes = true) }

    /**
     * Checks that [property] is a field of this scope, for [FormChecks].
     *
     * @throws IllegalArgumentException if it is not
     */
    internal fun requireField(property: KProperty0<*>) {
        fieldOf(property)
    }

    /**
     * The form fields this scope declares, in declaration order, each with its name, for a live one the code of its
     * event, and the name of its mark ([markOf]) when it has one: for the JVM tools that describe a scope.
     */
    internal fun declaredFormFields(): List<Triple<String, Int?, String?>> =
        fields.filter { it.param != null }.map { Triple(it.name, it.liveCode, it.mark?.name) }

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

    /**
     * Asks for a repaint for a change no field can name. A remote view sends the whole scope again: no field says what
     * changed. A change a field can name (inside the object it holds, or the same value shown again) is [touch].
     */
    fun changed() {
        // as a field's tick: a write that takes its tick between the clock and the store would miss the change
        changedWholeAt = STAMPING
        changedWholeAt = nextStamp()
        tellUpdater()
    }

    /** Tells what draws this scope that it changed. */
    private fun tellUpdater() {
        updater.load()?.invoke()
    }

    /**
     * Holds [field], under its property's name, refusing a name a prop of this scope has already: an override of a
     * declared property declares it a second time, and the view would get two values under one name.
     */
    private fun register(field: Field<*>) {
        require(fields.none { it.name == field.name }) {
            "${nameOf(field)} is declared twice: each prop goes to the client by its own name"
        }
        fields += field
    }

    /**
     * An observed field, starting at [initial]: what the view reads. What only the presenter reads is a field of the
     * presenter ([AbstractPresenter.state]).
     */
    protected fun <T> prop(initial: T): PropertyDelegateProvider<Scope, ReadWriteProperty<Scope, T>> =
        PropertyDelegateProvider { scope, property -> Field(scope, property.name, initial).also { scope.register(it) } }

    /**
     * An observed field that a failed navigation leaves as it was set: what it holds is not part of the composition but
     * something said to the user — a notice, the count of notices. A navigation that fails after emitting a notice
     * leaves it shown, next to the failure.
     */
    protected fun <T> keptProp(initial: T): PropertyDelegateProvider<Scope, ReadWriteProperty<Scope, T>> =
        PropertyDelegateProvider { scope, property ->
            Field(scope, property.name, initial, kept = true).also { scope.register(it) }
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
        val field = fieldOf(property)
        // a field that ever held a scope goes to a patch as a view's id: a silent value would leave the views behind it
        require(!field.scopes && !field.heldScope && value !is Scope) {
            "${this::class.simpleName}.${property.name} holds scopes: change it with an assignment, which the views follow"
        }
        @Suppress("UNCHECKED_CAST")
        (field as Field<T>).setSilently(value)
    }

    /**
     * Asks for [property], a field of this scope (looked up by name: pass a property of this scope), to be drawn again
     * with the value it holds: the same value must be shown again, or something inside it changed that the
     * assignment could not see. Only this field is drawn again: a remote client gets it alone, where [changed] sends
     * the whole scope. Nothing is journaled: the value does not change. Like a set, call it from the thread that
     * changes the field (an action): a touch and a set of the same field on two threads at once may leave the new
     * value with the older tick.
     *
     * ```kotlin
     * scope.touch(scope::notice)
     * ```
     */
    fun touch(property: KProperty0<*>) {
        fieldOf(property).touch()
        tellUpdater()
    }

    /**
     * The field behind [property], which must be one of this scope's. Looked up by name, then read once through the
     * property: the read reaches this scope's field only if the property is this scope's, and not the field of the
     * same name in another scope (`other::name`). The probe is the calling thread's own ([PROBE]), so a read of the
     * same field on another thread meanwhile neither passes nor fails it.
     */
    private fun fieldOf(property: KProperty0<*>): Field<*> {
        val field = fields.firstOrNull { it.name == property.name }
            ?: throw IllegalArgumentException("${this::class.simpleName}.${property.name} is not a field of this scope")
        val probe = Probe(field)
        val outer = PROBE.get()
        PROBE.set(probe)
        PROBING.incrementAndFetch()
        try {
            property.get()
        } finally {
            PROBING.decrementAndFetch()
            PROBE.set(outer)
        }
        require(probe.reached) { "${this::class.simpleName}.${property.name} is a field of another scope" }
        return field
    }

    /** What [fieldOf] looks for, on the thread that reads the property, and whether the read reached it. */
    private class Probe(val field: Field<*>) {
        var reached = false
    }

    /**
     * An observed list of scopes (the rows of a list, each one a view of its own): goes out as `"<name>ViewIds"`,
     * empty included. Replace the list to change it; the presenter reuses the rows that stay, by identity, and a row
     * that leaves the list leaves the screen.
     */
    protected fun <S : Scope> scopes(): PropertyDelegateProvider<Scope, ReadWriteProperty<Scope, List<S>>> =
        PropertyDelegateProvider { scope, property ->
            Field<List<S>>(scope, property.name, emptyList(), scopes = true).also { scope.register(it) }
        }

    /**
     * A file the view saves at once ([Download]): a one-time notice, which empties when the file is fetched — a remote
     * host empties it when the client fetched its address, a local view takes it with [setSilently] while drawing.
     * Sent again after a reconnection, a download not fetched yet is saved then; one fetched already is gone, and is
     * not saved twice. None to begin with.
     */
    protected fun downloadProp(): PropertyDelegateProvider<Scope, ReadWriteProperty<Scope, Download?>> =
        PropertyDelegateProvider { scope, property ->
            Field<Download?>(scope, property.name, null, download = true).also { scope.register(it) }
        }

    // :: What a navigation that fails gives back

    /**
     * The application this scope belongs to: set when the presenter is made with it (by
     * the navigation, for a presenter that implements [CubePresenter] itself), and passed on to every scope held in a
     * field of this one or in a list declared with [scopes], as it comes in — not to a scope inside a plain list, a map
     * or a value. While a navigation of that application runs, each field that changes
     * gives its first value to that navigation's journal ([ScopeJournal]), and a navigation that fails gives it back.
     */
    @Volatile
    private var app: CubeApplication? = null

    /** The application this scope belongs to, once it is bound to one. */
    internal val application: CubeApplication? get() = app

    /**
     * The presenter that holds this scope: the one made with it, or, for a segment or a row, the one of the scope that
     * first held it, until that one is released. What the user types in a form field runs under its guard ([input]).
     * `null` while no [AbstractPresenter] holds it.
     */
    @Volatile
    private var holder: AbstractPresenter<*, *>? = null

    /** The fields a failed navigation gives back (all but the kept ones), by name, with their values: for a probe. */
    internal fun journaledFields(): List<Pair<String, Any?>> = fields.filterNot { it.kept }.map { it.name to it.value }

    /**
     * Binds this scope, and every scope held in its fields, to [app]; it is held by [owner] unless a presenter not yet
     * released holds it already (a presenter's own scope, set into its parent's field).
     */
    internal fun attachTo(app: CubeApplication, owner: AbstractPresenter<*, *>? = null) {
        val current = holder
        val adopted = owner != null && current !== owner && (current == null || current.isReleased)
        if (this.app === app && !adopted) return
        this.app = app
        if (adopted) holder = owner
        for (field in fields) adopt(field.value, field.scopes)
    }

    /**
     * A scope that comes into a field of a bound scope (a segment, a row) belongs to the same application, and is
     * held by the same presenter.
     */
    private fun adopt(value: Any?, scopes: Boolean) {
        val app = app ?: return
        val owner = holder
        when {
            value is Scope -> value.attachTo(app, owner)
            scopes && value is Iterable<*> -> value.forEach { (it as? Scope)?.attachTo(app, owner) }
        }
    }

    internal class Field<T>(
        private val owner: Scope,
        val name: String,
        initial: T,
        val scopes: Boolean = false,
        /** A failed navigation leaves it as it was set ([keptProp]). */
        val kept: Boolean = false,
        /** It empties once the download it holds is fetched ([downloadProp]). */
        val download: Boolean = false,
        /** The form data name and the conversion of a form field ([field], [liveField]); `null` for any other. */
        val param: FormParam<T>? = null,
        /** The code of the event a form field that goes at once goes as ([liveField]); `null` for any other. */
        val liveCode: Int? = null,
        /** What a presenter keeps for itself ([AbstractPresenter.state]): no field of the scope's, and never drawn. */
        val state: Boolean = false,
        /** The name of the form field this one is the mark of ([markOf]); `null` for any other. */
        val marks: String? = null,
    ) : ReadWriteProperty<Any?, T>, ScopeJournal.Journaled {

        /** The mark of this form field ([markOf]), once declared; `null` for none. */
        @Volatile
        var mark: Field<*>? = null

        /** A form field that goes at once, as an event of its own ([liveField]). */
        val live: Boolean get() = liveCode != null

        /** What the presenter does when the user changes a form field; `null` while none is bound. */
        @Volatile
        var reaction: (suspend (T) -> Unit)? = null

        /** What runs after the reaction, each time an input changes the value ([afterInput]); replaced whole. */
        @Volatile
        var afterInput: List<suspend () -> Unit> = emptyList()

        @Volatile
        var value: T = frozen(checked(initial))
            private set

        /**
         * The tick of the last change ([stamp]): [STAMPING] while one is being made, so that a write that reads the
         * field meanwhile takes it, whatever value it finds, and the tick taken after the value is in place sends it
         * again if that one was the old.
         */
        @Volatile
        var changedAt: Long = 0L
            private set

        /** Whether the field ever held a scope: in a patch, its `null` goes as `"<name>ViewId"`. */
        @Volatile
        var heldScope: Boolean = initial is Scope
            private set

        override val current: Any? get() = value

        private fun stamped(next: T) {
            changedAt = STAMPING
            this.value = next
            if (next is Scope) heldScope = true
            changedAt = nextStamp()
        }

        override fun getValue(thisRef: Any?, property: KProperty<*>): T {
            if (PROBING.load() != 0) PROBE.get()?.let { if (it.field === this) it.reached = true }
            return value
        }

        override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) = assign(value)

        /** As an assignment to the property. */
        fun set(value: T) = assign(value)

        private fun assign(value: T) {
            if (this.value == value) return
            val previous = this.value
            val next = frozen(checked(value))
            if (!kept) owner.app?.navigation?.openJournal?.record(this, previous, next)
            stamped(next)
            owner.adopt(next, scopes || state)
            tellOwner()
            if (download && next is Download) {
                @Suppress("UNCHECKED_CAST")
                next.whenFetched { if (this.value === next) assign(null as T) }
            }
        }

        /** Asks for the redraw of the scope; what a presenter keeps for itself draws nothing. */
        private fun tellOwner() {
            if (!state) owner.tellUpdater()
        }

        /**
         * A list of scopes goes in a field declared with [scopes]: in a plain one ([prop], [keptProp]) its rows would not
         * belong to the application nor go as views, so the field refuses it.
         */
        private fun <V> checked(value: V): V {
            require(scopes || state || value !is Iterable<*> || value.none { it is Scope }) {
                "${owner.nameOf(this)} holds scopes in a list: declare it with scopes()"
            }
            return value
        }

        /** Stamped again with the value it holds, so the next patch carries it; [STAMPING] meanwhile, as a set. */
        fun touch() {
            changedAt = STAMPING
            changedAt = nextStamp()
        }

        /** Not stamped: what wrote it, the client typing, already has the value. */
        fun setSilently(value: T) {
            val next = frozen(checked(value))
            this.value = next
        }

        /**
         * What the user typed in a form field ([Scope.input]): in a turn of the application's actions, under the guard
         * of the presenter that holds the scope, so a released one takes nothing; the address is published again after
         * it.
         *
         * @throws IllegalStateException if the scope belongs to no application
         */
        suspend fun input(value: T) {
            val app = checkNotNull(owner.app) {
                "${owner::class.simpleName}.$name: an input in a scope that belongs to no application"
            }
            val presenter = owner.holder
            if (presenter != null) {
                presenter.guard { take(value) }
                return
            }
            // a presenter that implements CubePresenter itself has no guard: the failure goes as the guard's would
            app.runAction {
                try {
                    take(value)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    app.alertUnexpectedError(log, "During the input of ${owner::class.simpleName}.$name", e)
                } finally {
                    app.updateHistory()
                }
            }
        }

        /** The value [formData] holds for this form field, converted, and what inputs it. */
        fun typedIn(formData: Map<String, Any?>): suspend () -> Unit {
            val value = param!!.read(formData, owner.app)
            return { input(value) }
        }

        /** Held without a repaint and, when it changed, the reaction runs (guarded by its binder too). */
        private suspend fun take(value: T) {
            if (this.value == value) return
            setSilently(value)
            reaction?.invoke(value)
            for (next in afterInput) next()
        }

        /** Gives the field a value it had; like a set, it asks for a repaint only when that differs from the current. */
        @Suppress("UNCHECKED_CAST")
        override fun restore(value: Any?) {
            if (this.value == value) return
            stamped(value as T)
            tellOwner()
        }
    }

    companion object {

        private val log = Log.getLogger("Scope")

        /** The probe of [fieldOf] on each thread, and how many run: a field's read looks for one only while some do. */
        private val PROBE = ThreadLocalRef<Probe>()
        private val PROBING = AtomicInt(0)

        /** What gives a [Download] its address while a scope is written on this thread ([writingDownloads]). */
        private val DOWNLOAD_URLS = ThreadLocalRef<(Download) -> String?>()

        /**
         * Runs [block], in which a [Download] a scope writes, on this thread, carries the address [urlOf] gives it:
         * `{"name", "type", "url"}`, with `"inline": true` for one to show. Without it, a download goes with no address.
         * What serves the views (a remote host) writes its scopes in it; the content never goes in the message.
         */
        fun <T> writingDownloads(urlOf: (Download) -> String?, block: () -> T): T {
            val outer = DOWNLOAD_URLS.get()
            DOWNLOAD_URLS.set(urlOf)
            try {
                return block()
            } finally {
                DOWNLOAD_URLS.set(outer)
            }
        }

        /** The clock of changes, shared by every scope ([stamp]). */
        private val CLOCK = AtomicLong(0L)

        /** A field's [Field.changedAt] while it changes: later than any tick. */
        private const val STAMPING = Long.MAX_VALUE

        /**
         * The clock of changes as it is now, one for every scope: a view takes it before it writes a scope, and writes,
         * the next time, what changed after it ([write]). A change the writing misses is stamped later, and goes in the
         * next write: a value may go twice, none is missed.
         */
        fun stamp(): Long = CLOCK.load()

        internal fun nextStamp(): Long = CLOCK.incrementAndFetch()

        internal fun writeScopes(json: ExtensibleObjectOutput, name: String, rows: List<*>, viewIdOf: ((Scope) -> String)?) {
            if (viewIdOf == null) return
            json.name(name + "ViewIds").beginArray()
            for (row in rows) json.value(viewIdOf(row as Scope))
            json.endArray()
        }

        /**
         * Writes [value], which a field holds or a value inside it. [open] has the collections being written, each
         * inside the one before: one met again inside itself never ends.
         */
        internal fun writeValue(json: ExtensibleObjectOutput, value: Any?, open: MutableList<Any> = ArrayList()) {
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
                // one text for one value, the seconds always written: toString() leaves them out when they are zero
                is LocalDate -> json.value(IsoText.of(value)!!)
                is LocalDateTime -> json.value(IsoText.of(value)!!)
                is LocalTime -> json.value(IsoText.of(value)!!)
                is SortTerm<*> -> {
                    json.beginObject()
                    json.name("field").value(value.field.name)
                    json.name("descending").value(value.descending)
                    json.endObject()
                }
                is Download -> {
                    json.beginObject()
                    json.name("name").value(value.name)
                    json.name("type").value(value.type)
                    DOWNLOAD_URLS.get()?.invoke(value)?.let { json.name("url").value(it) }
                    if (value.isInline) json.name("inline").value(true)
                    json.endObject()
                }
                is PresenterBase, is CubeApplication, is Scope ->
                    throw IllegalStateException("it holds a ${value::class.simpleName}, which is no data")
                is ScopeValue -> value.writeJson(json)
                is Externalizable -> value.writeExternal(json)
                is Iterable<*> -> {
                    enter(value, open)
                    json.beginArray()
                    for (item in value) writeValue(json, item, open)
                    json.endArray()
                    open.removeAt(open.lastIndex)
                }
                is Map<*, *> -> {
                    enter(value, open)
                    json.beginObject()
                    for ((key, item) in value) {
                        json.name(key.toString())
                        writeValue(json, item, open)
                    }
                    json.endObject()
                    open.removeAt(open.lastIndex)
                }
                else -> throw IllegalStateException(
                    "a ${value::class.simpleName} can't be written as JSON; make it a ScopeValue"
                )
            }
        }

        /** [value], which holds others, is being written: refused inside itself. */
        private fun enter(value: Any, open: MutableList<Any>) {
            check(open.none { it === value }) { "a ${value::class.simpleName} leads back to itself" }
            open += value
        }
    }
}
