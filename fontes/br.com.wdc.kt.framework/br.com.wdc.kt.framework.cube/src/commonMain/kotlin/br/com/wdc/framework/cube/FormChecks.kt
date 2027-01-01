package br.com.wdc.framework.cube

import kotlin.reflect.KMutableProperty0

/**
 * The checks of a form, run as one: what is wrong with each field, shown in the mark declared next to it, and the
 * form's `submitted` and `changed`. A presenter makes it once, over its own scope ([AbstractPresenter.formChecks]),
 * and declares each field's checks in order:
 *
 * ```kotlin
 * class MemberScope : Scope() {
 *     var name: String? by field(FormParam.asString("name"), "")
 *     var nameError: Message? by markOf(::name)
 *     var card: String? by liveField(2, FormParam.asString("card"), "")
 *     var cardError: Message? by markOf(::card)
 *     var newsletter: Boolean? by liveField(3, FormParam.of("newsletter") { it == true }, false)
 *     var dirty: Boolean by prop(false)
 * }
 *
 * private val form = formChecks()
 *     .onSubmit(scope::name, scope::nameError, ::required)
 *     .onSubmit(scope::card, scope::cardError, ::required)
 *     .atOnce(scope::card, scope::cardError, ::checkDigit)
 *     .tracks(scope::newsletter)
 *     .changedIn(scope::dirty)
 *
 * private suspend fun onSave() {
 *     if (!form.submit()) return          // every field marked
 *     …
 * }
 * ```
 *
 * **A mark is declared next to its field** ([Scope.markOf]), which links them as the scope is made. A check names the
 * field and its mark, so the rule's answer is of the mark's type; the form refuses a field with no declared mark, and
 * a mark that is not the field's. Each field's mark has a type of its own.
 *
 * **A check** answers what is wrong with a value, `null` for nothing. One [at once][atOnce] marks the field as soon as
 * its value is wrong (a check digit that fails); one [on submit][onSubmit] only once the form was [submitted][submit]
 * (a required field left empty). A field's mark is the first of its checks, in the order declared, that finds
 * something wrong.
 *
 * **When they run.** Each input that changes a checked field, or one the form [tracks], runs them after the field's
 * reaction ([AbstractPresenter.onInput]), so a check reads the value the reaction kept, and makes the form
 * [changed]. They run guarded, as the reaction does, in the same turn. What the presenter sets itself (a record
 * loaded) is marked when it says so: [check], or [reset] for a new draft, neither submitted nor changed.
 *
 * **What a navigation that fails gives back**: the marks are fields of the scope, `submitted` and `changed` the
 * presenter's own state ([AbstractPresenter.state]), so they come back with the rest.
 */
class FormChecks internal constructor(
    private val scope: Scope,
    /** Runs a step of the form as an action of the presenter that made it. */
    private val guard: suspend (suspend () -> Unit) -> Unit,
    /** Keeps what to undo when that presenter is released. */
    private val onRelease: (() -> Unit) -> Unit,
) {

    /** A field's mark and its checks, in the order declared, each answering what is wrong with the value. */
    private class Marked<M : Any>(val mark: KMutableProperty0<M?>) {
        val checks = mutableListOf<(strict: Boolean) -> M?>()

        fun markOf(strict: Boolean): M? {
            for (check in checks) check(strict)?.let { return it }
            return null
        }

        fun mark(strict: Boolean) = mark.set(markOf(strict))
    }

    /** The marks, by the mark's name, in the order the fields were first named. */
    private val marks = LinkedHashMap<String, Marked<*>>()

    /** The fields whose input this form follows, by name. */
    private val followed = HashSet<String>()

    // the presenter's own state: a failed navigation takes it back, and no client gets it
    private var submittedState: Boolean by scope.state("submitted", false)
    private var changedState: Boolean by scope.state("changed", false)

    private var readChanged: () -> Boolean = { changedState }
    private var writeChanged: (Boolean) -> Unit = { changedState = it }

    /**
     * [rule] marks [field] in [mark], the mark declared next to it ([Scope.markOf]), as soon as it finds something
     * wrong with the field's value.
     *
     * @throws IllegalArgumentException if [field] is no form field of the scope, it has no declared mark, or [mark] is
     *   not that mark
     */
    fun <T, M : Any> atOnce(field: KMutableProperty0<T>, mark: KMutableProperty0<M?>, rule: (T) -> M?): FormChecks =
        add(field, mark, atOnce = true, rule)

    /** [rule] marks [field] in [mark] once the form was submitted; otherwise as [atOnce]. */
    fun <T, M : Any> onSubmit(field: KMutableProperty0<T>, mark: KMutableProperty0<M?>, rule: (T) -> M?): FormChecks =
        add(field, mark, atOnce = false, rule)

    /**
     * An input to [fields], form fields with no checks, makes the form changed too.
     *
     * @throws IllegalArgumentException if one is no form field of the scope
     */
    fun tracks(vararg fields: KMutableProperty0<*>): FormChecks {
        for (field in fields) follow(field)
        return this
    }

    /**
     * The form's [changed] is kept in [prop], a prop of the scope its view reads (a Save to enable, a dialog that asks
     * before it closes), from now on.
     *
     * @throws IllegalArgumentException if [prop] is no field of the scope
     */
    fun changedIn(prop: KMutableProperty0<Boolean>): FormChecks {
        scope.requireField(prop)
        val now = changed
        readChanged = prop::get
        writeChanged = prop::set
        prop.set(now)
        return this
    }

    /** The user tries to save: every field is marked; answers whether nothing is wrong. */
    fun submit(): Boolean {
        submittedState = true
        check()
        return valid()
    }

    /** Whether nothing is wrong, every check run as after a submit; marks nothing. */
    fun valid(): Boolean = marks.values.all { it.markOf(strict = true) == null }

    /** Marks the fields again, from what they hold now: after the presenter set them. */
    fun check() {
        val strict = submitted
        for (marked in marks.values) marked.mark(strict)
    }

    /** Something of the form outside its fields changed (a piece another presenter holds): changed, marked again. */
    fun markChanged() {
        writeChanged(true)
        check()
    }

    /** A new draft: neither submitted nor changed, and the fields marked again. */
    fun reset() {
        submittedState = false
        writeChanged(false)
        check()
    }

    /** Whether the user tried to save since the last [reset]. */
    val submitted: Boolean get() = submittedState

    /** Whether an input changed the form since the last [reset], or [markChanged] said so. */
    val changed: Boolean get() = readChanged()

    private fun <T, M : Any> add(
        field: KMutableProperty0<T>,
        mark: KMutableProperty0<M?>,
        atOnce: Boolean,
        rule: (T) -> M?,
    ): FormChecks {
        follow(field)
        scope.requireMark(field, mark)
        @Suppress("UNCHECKED_CAST") // the scope declared the mark as this field's: one mark, one property, one type
        val marked = marks.getOrPut(mark.name) { Marked(mark) } as Marked<M>
        marked.checks += { strict -> if (atOnce || strict) rule(field.get()) else null }
        return this
    }

    private fun follow(field: KMutableProperty0<*>) {
        if (field.name in followed) {
            // the same field of this scope: a field of another scope of the same name would be no form field here
            scope.requireField(field)
            return
        }
        val stop = scope.afterInput(field) { guard { markChanged() } }
        followed += field.name
        onRelease(stop)
    }
}
