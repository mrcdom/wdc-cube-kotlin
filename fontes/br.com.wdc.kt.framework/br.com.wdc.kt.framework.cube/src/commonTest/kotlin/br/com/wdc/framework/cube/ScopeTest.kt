package br.com.wdc.framework.cube

import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate

class ScopeTest {

    init {
        JsonOutputFactory.installCommon()
    }

    private class TestScope : Scope() {
        var name: String? by prop(null)
        var count: Int by prop(0)
        var items: List<String> by prop(emptyList())
        val tags = mutableListOf<String>()

    }

    @Test
    fun assigningADifferentValue_tellsTheUpdater_andTheSameValueDoesNot() {
        val scope = TestScope()
        var changes = 0
        scope.setUpdater { changes++ }

        scope.name = "a"
        scope.count = 1
        assertEquals(2, changes)

        scope.name = "a"
        scope.count = 1
        scope.items = emptyList()
        assertEquals(2, changes, "equal values are not a change")

        scope.items = listOf("x")
        scope.items = listOf("x")
        assertEquals(3, changes, "lists compare by content")
    }

    @Test
    fun aChangeInsideAnObject_needsChanged() {
        val scope = TestScope()
        var changes = 0
        scope.setUpdater { changes++ }

        scope.tags += "inside"
        assertEquals(0, changes, "the field cannot see a mutation inside the object")
        scope.changed()
        assertEquals(1, changes)
    }

    @Test
    fun aScopeWithNoUpdater_justKeepsTheValues() {
        val scope = TestScope()
        scope.count = 3
        scope.changed()
        assertEquals(3, scope.count)
    }

    @Test
    fun clearUpdater_takesBackOnlyTheUpdaterGiven() {
        val scope = TestScope()
        var old = 0
        var new = 0
        val oldUpdater: () -> Unit = { old++ }
        val newUpdater: () -> Unit = { new++ }

        scope.setUpdater(oldUpdater)
        scope.count = 1
        // another view starts drawing the scope; the old one stops afterwards
        scope.setUpdater(newUpdater)
        scope.clearUpdater(oldUpdater)
        scope.count = 2
        assertEquals(1, old)
        assertEquals(1, new, "the old view did not take the new view's updater")

        scope.clearUpdater(newUpdater)
        scope.count = 3
        assertEquals(1, new, "no one is told after the updater is taken back")
    }

    private class Holder : Scope() {
        var content: Scope? by prop(null)
        var rows: List<TestScope> by scopes()
    }

    @Test
    fun aScopeInAField_goesAsTheIdOfItsView() {
        val ids = mutableMapOf<Scope, String>()
        val viewIdOf = { s: Scope -> ids.getOrPut(s) { "v:${ids.size + 1}" } }
        val holder = Holder().apply { content = TestScope(); rows = listOf(TestScope(), TestScope()) }
        assertEquals(
            """{"#":"h:1","contentViewId":"v:1","rowsViewIds":["v:2","v:3"]}""",
            holder.toJson("h:1", viewIdOf),
        )
        assertEquals("""{"#":"h:1","rowsViewIds":[]}""", Holder().toJson("h:1", viewIdOf), "an empty list still goes")
        assertEquals("""{"#":"h:1"}""", holder.toJson("h:1"), "without viewIdOf, the scopes are left out")
    }

    private class Misdeclared : Scope() {
        var rows: List<Any> by prop(emptyList())
    }

    private class MisdeclaredFromTheStart : Scope() {
        @Suppress("unused")
        val rows: List<Any> by prop(listOf(TestScope()))
    }

    @Test
    fun aListOfScopesInAPlainField_isRefused_asItGoesIn() {
        val scope = Misdeclared()
        val error = assertFailsWith<IllegalArgumentException> { scope.rows = listOf(1, TestScope()) }
        assertTrue("scopes()" in error.message.orEmpty(), error.message)
        assertEquals(emptyList(), scope.rows, "the field keeps what it had")
        scope.rows = listOf(1, 2)
        assertEquals(listOf<Any>(1, 2), scope.rows, "a list of values goes in")
        assertFailsWith<IllegalArgumentException>("a field starting at one is refused too") { MisdeclaredFromTheStart() }
    }

    private enum class Color { RED }

    private class Point(val x: Int, val y: Int) : ScopeValue {
        override fun writeJson(json: ExtensibleObjectOutput) {
            json.beginObject().name("x").value(x.toLong()).name("y").value(y.toLong()).endObject()
        }
    }

    private class WireScope : Scope() {
        var title: String? by prop("Cart")
        var blank: String? by prop("  ")
        var missing: String? by prop(null)
        var count: Int by prop(0)
        var price: Double by prop(2.5)
        var open: Boolean by prop(false)
        var color: Color by prop(Color.RED)
        var points: List<Point> by prop(listOf(Point(1, 2)))
        var tags: Map<String, Long> by prop(mapOf("a" to 1L))
    }

    @Test
    fun write_sendsTheFieldsInOrder_byTheirRules() {
        assertEquals(
            """{"#":"v:1","title":"Cart","count":0,"price":2.5,"open":false,"color":"RED",""" +
                """"points":[{"x":1,"y":2}],"tags":{"a":1}}""",
            WireScope().toJson("v:1"),
        )
    }

    @Test
    fun write_ofAValueItCannotWrite_namesTheField() {
        class Odd : Scope() {
            var thing: Any? by prop(Any())
        }
        val e = assertFailsWith<IllegalStateException> { Odd().toJson("v:1") }
        assertEquals("Odd.thing cannot be written: a Any can't be written as JSON; make it a ScopeValue", e.message)
    }

    /** A tab's presenter, which no client is sent. */
    private class TabPresenter : PresenterBase {
        override val app: CubeApplication get() = error("made for no application")
        override val scope: Scope = TestScope()
    }

    private class AnyScope : Scope() {
        var value: Any? by prop(null)
    }

    private fun failureOf(value: Any): String? {
        val scope = AnyScope()
        scope.value = value
        return assertFailsWith<IllegalStateException> { scope.toJson("v1") }.message
    }

    @Test
    fun whatIsNoData_failsNamingTheProp_atAnyDepth() {
        assertEquals(
            "AnyScope.value cannot be written: it holds a TabPresenter, which is no data",
            failureOf(mapOf("data" to listOf(TabPresenter()))),
        )
        assertEquals(
            "AnyScope.value cannot be written: it holds a TestScope, which is no data",
            failureOf(mapOf("data" to TestScope())),
        )
    }

    @Test
    fun aValueThatLeadsBackToItself_failsNamingTheProp() {
        val node = ArrayList<Any>()
        node.add(listOf(mapOf("again" to node)))
        val message = failureOf(listOf(node)).orEmpty()
        assertTrue(message.startsWith("AnyScope.value cannot be written: a "), message)
        assertTrue(message.endsWith(" leads back to itself"), message)
    }

    @Test
    fun theSameValueTwice_sideBySide_isWrittenTwice() {
        val line = listOf(1, 2)
        val scope = AnyScope()
        scope.value = listOf(line, line)
        assertEquals("""{"#":"v1","value":[[1,2],[1,2]]}""", scope.toJson("v1"))
    }

    private class ChildHolder : Scope() {
        var child: Scope? by prop(EmptyScope())
    }

    @Test
    fun aFieldThatOnceHeldAScope_isNotSetSilently_evenWhenItHoldsNoneNow() {
        val holder = ChildHolder()
        holder.child = null
        assertFailsWith<IllegalArgumentException> { holder.setSilently(holder::child, null) }
    }

    private class Buttons : Scope() {
        val onBuy = event(1)
        val onMeasure = event(2, silent = true)
    }

    @Test
    fun aSilentEvent_saysSo_fromItsDeclaration() {
        val buttons = Buttons()
        assertFalse(buttons.onBuy.silent)
        assertTrue(buttons.onMeasure.silent)
    }

    private class Receipt(val number: Int, val file: Download, val days: List<LocalDate>) : ScopeValue {
        override fun writeJson(json: ExtensibleObjectOutput) {
            json.beginObject().name("number").value(number.toLong())
            json.name("file")
            ScopeValue.write(json, file)
            json.name("days")
            ScopeValue.write(json, days)
            json.endObject()
        }
    }

    private class ReceiptsScope : Scope() {
        var receipts: List<Receipt> by prop(emptyList())
    }

    @Test
    fun aStructure_writesADownloadItHolds_withItsAddress_andWhateverAFieldMayHold() {
        val scope = ReceiptsScope()
        val file = Download.of("r7.pdf", "application/pdf", byteArrayOf(1)).inline()
        scope.receipts = listOf(Receipt(7, file, listOf(LocalDate(2027, 1, 2))))
        val out = JsonOutputFactory.createStringOutput()
        Scope.writingDownloads({ if (it === file) "/files/7" else null }) { scope.write("v:1", out.output) }
        val json = out.resultString()
        assertTrue(
            json.contains(
                """{"number":7,"file":{"name":"r7.pdf","type":"application/pdf","url":"/files/7","inline":true},"days":["2027-01-02"]}""",
            ),
            json,
        )
        assertFailsWith<IllegalStateException> { ScopeValue.write(JsonOutputFactory.createStringOutput().output, scope) }
    }
}
