package br.com.wdc.framework.cube

import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** A form's checks: each field's mark next to it, at once or once submitted, and the form's states ([FormChecks]). */
class FormChecksTest {

    init {
        JsonOutputFactory.installCommon()
    }

    private class App(places: List<CubePlace> = emptyList()) : CubeApplication(places) {
        val alerts = mutableListOf<String>()

        override fun updateHistory() {}

        override fun alertUnexpectedError(logger: Log, message: String, e: Throwable) {
            alerts += "$message: ${e.message}"
        }
    }

    private class MemberScope : Scope() {
        val onSave = event(1)
        var name: String? by field(FormParam.asString("name"), "")
        var nameError: String? by markOf(::name)
        var card: String? by liveField(2, FormParam.asString("card"), "")
        var cardError: String? by markOf(::card)
        var newsletter: Boolean? by liveField(3, FormParam.of("newsletter") { it == true }, false)
        var dirty: Boolean by prop(false)
        var other: String? by prop(null)
    }

    private class MemberPresenter(app: App) : AbstractCubePresenter<App, MemberScope>(app, MemberScope()) {
        var saved = false

        val form = formChecks()
            .onSubmit(scope::name, scope::nameError, ::required)
            .onSubmit(scope::card, scope::cardError, ::required)
            .atOnce(scope::card, scope::cardError, ::checkDigit)
            .tracks(scope::newsletter)
            .changedIn(scope::dirty)

        init {
            scope.onSave.bind { saved = form.submit() }
            scope.onInput(scope::card) { typed -> scope.card = typed?.filter { it.isDigit() } }
        }

        fun letGo() = leave()

        companion object {
            fun required(value: String?): String? = if (value.isNullOrBlank()) "required" else null

            fun checkDigit(card: String?): String? =
                if (card != null && card.length == 11 && !card.endsWith("0")) "wrong digit" else null
        }
    }

    @Test
    fun aWrongValueIsMarkedAtOnce_aRequiredFieldOnlyOnceSubmitted() = runTest {
        val presenter = MemberPresenter(App())
        val scope = presenter.scope

        scope.input(scope::card, "123.456.789-01")
        assertEquals("12345678901", scope.card, "the reaction ran first: the check reads the value it kept")
        assertEquals("wrong digit", scope.cardError)
        assertNull(scope.nameError, "nothing required is marked before a submit")

        scope.input(scope::card, "")
        assertNull(scope.cardError)

        scope.dispatch(1, emptyMap())
        assertFalse(presenter.saved)
        assertTrue(presenter.form.submitted)
        assertEquals("required", scope.nameError)
        assertEquals("required", scope.cardError, "the first of a field's checks that finds something")

        scope.sync(mapOf("name" to "Ana"))
        assertNull(scope.nameError, "once submitted, an input marks again")
        scope.dispatch(2, mapOf("card" to "12345678900"))
        assertNull(scope.cardError)
        assertTrue(presenter.form.valid())

        scope.dispatch(1, emptyMap())
        assertTrue(presenter.saved)
    }

    @Test
    fun aReactionThatFails_leavesTheChecksRunning_overTheValueTheFieldHolds() = runTest {
        val app = App()
        val scope = MemberScope()
        object : AbstractCubePresenter<App, MemberScope>(app, scope) {
            val form = formChecks().atOnce(scope::name, scope::nameError) { if (it == "bad") "wrong" else null }

            init {
                scope.onInput(scope::name) { if (it == "good") throw IllegalStateException("the lookup failed") }
            }
        }

        scope.input(scope::name, "bad")
        assertEquals("wrong", scope.nameError)
        scope.input(scope::name, "good")

        assertNull(scope.nameError, "the mark speaks of the value on the screen")
        assertEquals(1, app.alerts.size)
    }

    @Test
    fun aMark_goesToTheViewAsAPropOfItsOwn() = runTest {
        val presenter = MemberPresenter(App())
        val scope = presenter.scope
        val at = Scope.stamp()

        scope.input(scope::card, "12345678901")

        val out = JsonOutputFactory.createStringOutput()
        scope.write("v:1", out.output, at, null)
        val patch = out.resultString()
        assertTrue(patch.contains("\"cardError\":\"wrong digit\""), patch)
        assertTrue(patch.contains("\"dirty\":true"), patch)
        assertFalse(patch.contains("submitted") || patch.contains("FormChecks"), "the form's states go nowhere: $patch")
    }

    @Test
    fun anInputMakesTheFormChanged_andAResetTakesItBack() = runTest {
        val presenter = MemberPresenter(App())
        val scope = presenter.scope
        val form = presenter.form

        assertFalse(form.changed)
        scope.dispatch(3, mapOf("newsletter" to true))
        assertTrue(form.changed, "a tracked field with no checks counts")
        assertTrue(scope.dirty, "the view reads it in the prop it is kept in")

        form.submit()
        assertEquals("required", scope.nameError)

        form.reset()
        assertFalse(form.changed)
        assertFalse(form.submitted)
        assertFalse(scope.dirty)
        assertNull(scope.nameError, "a new draft is marked again, not strictly")

        form.markChanged()
        assertTrue(form.changed, "what changes outside the fields says so")
    }

    @Test
    fun whatThePresenterSets_isMarkedWhenItSaysSo() {
        val presenter = MemberPresenter(App())
        val scope = presenter.scope

        scope.card = "12345678901"
        assertNull(scope.cardError, "setting is no input")
        assertFalse(presenter.form.changed)

        presenter.form.check()
        assertEquals("wrong digit", scope.cardError)
        assertFalse(presenter.form.valid(), "valid() runs every check as after a submit")
        assertNull(scope.nameError, "and marks nothing")
    }

    @Test
    fun aCheckThatFails_isTheActionsFailure() = runTest {
        val app = App()
        val presenter = object : AbstractCubePresenter<App, MemberScope>(app, MemberScope()) {
            val form = formChecks().atOnce(scope::name, scope::nameError) { error("the rule fails") }
        }

        presenter.scope.input(presenter.scope::name, "Ana")

        assertEquals("Ana", presenter.scope.name, "the value was taken")
        assertEquals(1, app.alerts.size, "the failure goes to the presenter, as a reaction's does: ${app.alerts}")
        assertTrue(presenter.form.changed)
    }

    @Test
    fun aReleasedPresenter_letsGoOfItsChecks() = runTest {
        val presenter = MemberPresenter(App())
        val scope = presenter.scope
        presenter.letGo()

        scope.input(scope::name, "Ana")

        assertFalse(presenter.form.changed)
    }

    @Test
    fun aMarkIsNamedAfterItsField_andAFieldOfAnotherScopeIsRefused() {
        val app = App()
        val other = MemberScope()
        val fails = { checks: FormChecks.() -> Unit ->
            assertFailsWith<IllegalArgumentException> {
                object : AbstractCubePresenter<App, MemberScope>(app, MemberScope()) {
                    init {
                        formChecks().checks()
                    }
                }
            }.message!!
        }

        val ofAnother = fails { atOnce(other::name, other::nameError) { null } }
        assertTrue(ofAnother.contains("of another scope"), ofAnother)

        val asMark = object : AbstractCubePresenter<App, MemberScope>(app, MemberScope()) {
            val notTheMark = assertFailsWith<IllegalArgumentException> {
                formChecks().atOnce(scope::name, scope::cardError) { null }
            }
            val notDeclared = assertFailsWith<IllegalArgumentException> {
                formChecks().atOnce(scope::name, scope::other) { null }
            }
            val noField = assertFailsWith<IllegalArgumentException> {
                formChecks().atOnce(scope::other, scope::nameError) { null }
            }
            val noMark = assertFailsWith<IllegalArgumentException> {
                formChecks().tracks(scope::newsletter).atOnce(scope::newsletter, scope::nameError) { null }
            }
        }
        val notTheMark = asMark.notTheMark.message!!
        assertTrue(notTheMark.contains("is not the mark of name: nameError is"), notTheMark)
        assertTrue(asMark.notDeclared.message!!.contains("is not the mark of name"), asMark.notDeclared.message)
        assertTrue(asMark.noField.message!!.contains("is no form field"), asMark.noField.message)
        assertTrue(asMark.noMark.message!!.contains("newsletter has no mark"), asMark.noMark.message)
    }

    /** A mark is declared next to its field, and the scope checks the link as it is made. */
    @Test
    fun aMark_isDeclaredNextToItsField_andTheScopeChecksTheLink() {
        class Misnamed : Scope() {
            var card: String? by field(FormParam.asString("card"), "")
            var cardMark: String? by markOf(::card)
        }
        class Twice : Scope() {
            var card: String? by field(FormParam.asString("card"), "")
            var cardError: String? by markOf(::card)
            var cardErrorToo: String? by markOf(::card)
        }
        class OfAProp : Scope() {
            var card: String? by prop("")
            var cardError: String? by markOf(::card)
        }
        class Before : Scope() {
            var cardError: String? by markOf(::card)
            var card: String? by field(FormParam.asString("card"), "")
        }
        class OfAnother(other: MemberScope) : Scope() {
            var card: String? by field(FormParam.asString("card"), "")
            var nameError: String? by markOf(other::name)
        }

        val misnamed = assertFailsWith<IllegalArgumentException> { Misnamed() }.message!!
        assertTrue(misnamed.contains("the mark of card is named after it, cardError"), misnamed)
        val twice = assertFailsWith<IllegalArgumentException> { Twice() }.message!!
        assertTrue(twice.contains("cardErrorToo") && twice.contains("card has a mark already"), twice)
        val ofAProp = assertFailsWith<IllegalArgumentException> { OfAProp() }.message!!
        assertTrue(ofAProp.contains("marks no form field") && ofAProp.contains("is no form field"), ofAProp)
        val before = assertFailsWith<IllegalArgumentException> { Before() }.message!!
        assertTrue(before.contains("marks no form field declared before it"), before)
        val ofAnother = assertFailsWith<IllegalArgumentException> { OfAnother(MemberScope()) }.message!!
        assertTrue(ofAnother.contains("of this scope") || ofAnother.contains("of another scope"), ofAnother)

        // the mark is a prop as any other on the wire, under its own name
        val scope = MemberScope().apply { cardError = "wrong digit" }
        assertTrue(scope.declaredProps().any { it.first == "cardError" })
        assertEquals("cardError", scope.declaredFormFields().single { it.first == "card" }.third)
    }

    /** The form's place, and one inside it that submits the form, marks a field, changes the form and fails. */
    private companion object {
        val ROOT = CubePlace.root("checks") { app: App -> TestRoot(app) }
        val FORM = ROOT.child("checks-form") { app: App -> MemberPresenter(app) }
        val BROKEN = FORM.child("checks-broken") { app: App ->
            object : AbstractCubePresenter<App, EmptyScope>(app, EmptyScope()) {
                override suspend fun applyParameters(
                    intent: CubeIntent,
                    initialization: Boolean,
                    deepest: Boolean,
                ): Boolean {
                    val form = app.getPresenter(FORM.id) as MemberPresenter
                    form.scope.card = "12345678901"
                    form.form.submit()
                    form.form.markChanged()
                    throw IllegalStateException("broken")
                }
            }
        }
    }

    @Test
    fun aFailedNavigation_givesBackTheMarks_andTheFormsStates() = runTest {
        val app = App(listOf(ROOT, FORM, BROKEN))
        assertTrue(app.flip(FORM))
        val presenter = app.getPresenter(FORM.id) as MemberPresenter

        assertFailsWith<IllegalStateException> { app.flip(BROKEN) }

        assertSame(presenter, app.getPresenter(FORM.id))
        assertFalse(presenter.form.submitted, "submitted is a value of the scope: given back")
        assertFalse(presenter.form.changed, "and so is changed")
        assertFalse(presenter.scope.dirty, "and the prop it is kept in (changedIn)")
        assertNull(presenter.scope.nameError)
        assertNull(presenter.scope.cardError)
        assertEquals("", presenter.scope.card)
    }
}
