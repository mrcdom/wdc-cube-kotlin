package br.com.wdc.framework.cube

import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A form's fields: one declaration each, kept for the next event or live as a silent event ([Scope.field]). */
class FormFieldTest {

    init {
        JsonOutputFactory.installCommon()
    }

    private class App : CubeApplication() {
        val alerts = mutableListOf<String>()
        var published = 0

        override fun updateHistory() {
            published++
        }

        override fun alertUnexpectedError(logger: Log, message: String, e: Throwable) {
            alerts += "$message: ${e.message}"
        }
    }

    private class AddressScope : Scope() {
        val onSave = event(1)
        var street: String? by field(FormParam.asString("street"), "")
        var postalCode: String? by liveField(2, FormParam.asString("postalCode"), "")
        var number: Int? by field(FormParam.asInt("number"), null)
        val onLabel = eventOf(3, FormParam.asString("p.label"))
    }

    private class AddressPresenter(app: App, scope: AddressScope = AddressScope()) :
        AbstractCubePresenter<App, AddressScope>(app, scope) {
        val calls = mutableListOf<String>()

        init {
            scope.onSave.bind { calls += "save ${scope.street} ${scope.number}" }
            scope.onInput(scope::postalCode, ::onPostalCode)
            scope.onInput(scope::street) { street ->
                calls += "street $street"
                check(street != "fails") { "fails" }
            }
        }

        private fun onPostalCode(postalCode: String?) {
            calls += "postalCode $postalCode"
            scope.postalCode = postalCode?.filter { it.isDigit() }
        }

        fun letGo() = leave()
    }

    private fun json(scope: Scope, since: Long?): String? {
        val out = JsonOutputFactory.createStringOutput()
        return if (scope.write("v:1", out.output, since, null) == null) null else out.resultString()
    }

    @Test
    fun aFieldGoesWithTheNextEvent_heldWithoutARepaint_andItsReactionRunsOnAChange() = runTest {
        val presenter = AddressPresenter(App())
        val scope = presenter.scope
        var repaints = 0
        scope.setUpdater { repaints++ }
        val at = Scope.stamp()

        scope.sync(mapOf("street" to "Main St", "number" to "7"))
        scope.dispatch(1, emptyMap())

        assertEquals(listOf("street Main St", "save Main St 7"), presenter.calls)
        assertEquals(0, repaints, "what the user typed is not drawn again: the view shows it")
        assertNull(json(scope, at), "and it does not go back to the view that typed it")

        scope.sync(mapOf("street" to "Main St"))
        scope.sync(emptyMap())
        assertEquals(2, presenter.calls.size, "the same value, or none, runs no reaction")
        assertEquals(7, scope.number)
    }

    @Test
    fun aLiveFieldGoesAsItsOwnSilentEvent_andWhatTheReactionWritesBackGoesOut() = runTest {
        val presenter = AddressPresenter(App())
        val scope = presenter.scope
        val event = scope.declaredEvents().single { it.code == 2 }
        assertTrue(event.silent)
        assertEquals(listOf("postalCode"), event.formParams.map { it.name })

        val at = Scope.stamp()
        scope.dispatch(2, mapOf("postalCode" to "01310-100"))

        assertEquals(listOf("postalCode 01310-100"), presenter.calls)
        assertEquals("01310100", scope.postalCode)
        assertEquals("""{"#":"v:1","~":true,"postalCode":"01310100"}""", json(scope, at), "a value normalized goes out")

        val after = Scope.stamp()
        scope.dispatch(2, mapOf("postalCode" to "01310100"))
        assertEquals(1, presenter.calls.size, "the value the host holds already runs no reaction")
        assertNull(json(scope, after))
    }

    @Test
    fun aLiveFieldIsNotReadWithTheNextEvent() = runTest {
        val presenter = AddressPresenter(App())
        presenter.scope.sync(mapOf("postalCode" to "123"))
        assertEquals(emptyList(), presenter.calls)
        assertEquals("", presenter.scope.postalCode)
    }

    @Test
    fun aLocalViewWritesWithInput_andAReactionThatFailsIsTheActionsFailure() = runTest {
        val app = App()
        val presenter = AddressPresenter(app)

        presenter.scope.input(presenter.scope::street, "fails")

        assertEquals("fails", presenter.scope.street)
        assertEquals(1, app.alerts.size, app.alerts.toString())
    }

    @Test
    fun aReleasedPresenterLetsGoOfItsReactions_theNextOneBindsThemAgain() = runTest {
        val app = App()
        val scope = AddressScope()
        val first = AddressPresenter(app, scope)
        first.letGo()

        val second = AddressPresenter(app, scope)
        scope.dispatch(2, mapOf("postalCode" to "1-2"))

        assertEquals(emptyList(), first.calls)
        assertEquals(listOf("postalCode 1-2"), second.calls)
    }

    @Test
    fun aReactionIsBoundOnce() {
        val presenter = AddressPresenter(App())
        assertFailsWith<IllegalStateException> { presenter.bindAgain() }
    }

    private fun AddressPresenter.bindAgain() = scope.bindInput(scope::postalCode) {}

    @Test
    fun whatTheClientGetsWrong_isItsMistake_andNoneOfTheFormDataIsTaken() = runTest {
        val presenter = AddressPresenter(App())
        val scope = presenter.scope

        // a value that does not convert
        assertFailsWith<ClientInputException> { scope.sync(mapOf("street" to "Elm St", "number" to "seven")) }
        // a name that is neither a field nor a value of an event
        val unknown = assertFailsWith<ClientInputException> { scope.sync(mapOf("street" to "Elm St", "city" to "X")) }
        assertTrue(unknown.message!!.contains("'city'"), unknown.message)

        assertEquals("", scope.street)
        assertNull(scope.number)
        assertEquals(emptyList(), presenter.calls)

        // a value of an event goes in the form data too, and is not a field
        scope.sync(mapOf("street" to "Elm St", "p.label" to "home"))
        assertEquals("Elm St", scope.street)
    }

    @Test
    fun aFieldIsDeclaredUnderItsOwnName_neverCiphered_andItsCodeIsTheScopes() {
        class Prefixed : Scope() {
            var street: String? by field(FormParam.asString("p.street"), "")
        }
        val prefixed = assertFailsWith<IllegalArgumentException> { Prefixed() }
        assertTrue(prefixed.message!!.contains("under its own name, street, not p.street"), prefixed.message)

        class Secret : Scope() {
            var password: String by field(FormParam.ciphered("password"), "")
        }
        assertFailsWith<IllegalArgumentException> { Secret() }

        class Twice : Scope() {
            val onSave = event(1)
            var postalCode: String? by liveField(1, FormParam.asString("postalCode"), "")
        }
        assertFailsWith<IllegalStateException> { Twice() }

        class Files : Scope() {
            var files: List<ChosenFile> by field(FormParam.files("files"), emptyList())
        }
        val files = assertFailsWith<IllegalArgumentException> { Files() }
        assertTrue(files.message!!.contains("holds a text, a number, a boolean, an enum, a day"), files.message)

        class Order : Scope() {
            var order: List<br.com.wdc.framework.commons.lang.SortTerm<AlertSeverity>> by
                field(FormParam.asSort<AlertSeverity>("order"), emptyList())
        }
        assertFailsWith<IllegalArgumentException> { Order() }

        class Shared : Scope() {
            var street: String? by field(FormParam.asString("street"), "")
            val onStreet = eventOf(1, FormParam.asString("street"))
        }
        assertFailsWith<IllegalStateException> { Shared() }
    }

    @Test
    fun inputIsForAFormFieldOnly() = runTest {
        class Plain : Scope() {
            var name: String by prop("")
        }
        val plain = Plain()
        assertFailsWith<IllegalArgumentException> { plain.input(plain::name, "x") }
    }

    @Test
    fun aScopeOfNoApplication_takesNoInput() = runTest {
        val scope = AddressScope()
        assertFailsWith<IllegalStateException> { scope.input(scope::street, "Oak St") }
        assertEquals("", scope.street)
    }

    @Test
    fun aReleasedPresenter_takesNothingTyped() = runTest {
        val app = App()
        val presenter = AddressPresenter(app)
        presenter.letGo()

        presenter.scope.input(presenter.scope::street, "Oak St")
        presenter.scope.sync(mapOf("number" to "7"))

        assertEquals("", presenter.scope.street)
        assertNull(presenter.scope.number)
        assertEquals(emptyList(), presenter.calls)
    }

    @Test
    fun theAddressIsPublishedAgain_afterEveryInput() = runTest {
        val app = App()
        val presenter = AddressPresenter(app)

        presenter.scope.input(presenter.scope::number, 7)
        assertEquals(1, app.published, "a field with no reaction")
        presenter.scope.input(presenter.scope::number, 7)
        assertEquals(2, app.published, "a value that did not change")
    }

    @Test
    fun aSegment_isHeldByThePresenterOfTheScopeThatHoldsIt() = runTest {
        class PageScope : Scope() {
            var address: AddressScope? by prop(null)
        }

        class PagePresenter(app: App) : AbstractCubePresenter<App, PageScope>(app, PageScope()) {
            fun letGo() = leave()
        }
        val page = PagePresenter(App())
        val segment = AddressScope()
        page.scope.address = segment

        segment.input(segment::street, "Oak St")
        assertEquals("Oak St", segment.street)

        page.letGo()
        segment.input(segment::street, "Elm St")
        assertEquals("Oak St", segment.street, "its presenter was released")
    }
}
