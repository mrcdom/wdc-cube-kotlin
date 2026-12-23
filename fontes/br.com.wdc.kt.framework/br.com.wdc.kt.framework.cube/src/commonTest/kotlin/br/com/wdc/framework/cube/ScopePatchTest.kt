package br.com.wdc.framework.cube

import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A scope written for a view that already has it goes as a patch of the fields changed since ([Scope.write]). */
class ScopePatchTest {

    init {
        JsonOutputFactory.installCommon()
    }

    private class Inner : Scope()

    private class Page : Scope() {
        var name: String? by prop("a")
        var count: Int by prop(0)
        var panel: Scope? by prop(null)
        var rows: List<Inner> by scopes()
        var typed: String? by prop(null)
        var shown: Any? by prop(null)
    }

    /** Writes [scope] as a view whose client has it as it was at [since]; the tick to give the next write. */
    private fun write(scope: Scope, since: Long?): Pair<String?, Long> {
        val at = Scope.stamp()
        val out = JsonOutputFactory.createStringOutput()
        val written = scope.write("v:1", out.output, since) { _, _ -> "c:2" }
        return (if (written == null) null else out.resultString()) to at
    }

    @Test
    fun theFirstWrite_isWhole_andTheNext_onlyWhatChanged() {
        val page = Page()
        val (first, at) = write(page, null)
        assertEquals("""{"#":"v:1","name":"a","count":0,"rowsViewIds":[]}""", first)

        page.count = 1
        val (patch, _) = write(page, at)
        assertEquals("""{"#":"v:1","~":true,"count":1}""", patch)
    }

    @Test
    fun aTouchedField_goesAlone_withTheValueItHolds() {
        val page = Page()
        val (_, at) = write(page, null)
        var told = 0
        page.setUpdater { told++ }

        page.touch(page::count)

        assertEquals(1, told, "a touch asks for a repaint")
        val (patch, _) = write(page, at)
        assertEquals("""{"#":"v:1","~":true,"count":0}""", patch)
    }

    @Test
    fun aFieldOfAnotherScope_isRefused_byTouchAndBySetSilently() {
        val page = Page()
        val other = Page()
        var told = 0
        page.setUpdater { told++ }

        assertFailsWith<IllegalArgumentException> { page.touch(other::count) }
        assertFailsWith<IllegalArgumentException> { page.setSilently(other::typed, "x") }

        assertEquals(0, told)
        assertNull(other.typed)
        page.setSilently(page::typed, "x")
        assertEquals("x", page.typed)
    }

    @Test
    fun nothingChanged_writesNothing() {
        val page = Page()
        val (_, at) = write(page, null)
        page.count = 0
        val (patch, _) = write(page, at)
        assertNull(patch, "the same value is no change")
    }

    @Test
    fun aValueTheWholeLeavesOut_goesAsNull_underTheNameItWouldUse() {
        val page = Page()
        page.panel = Inner()
        val (_, at) = write(page, null)

        page.name = null
        page.panel = null
        val (patch, _) = write(page, at)
        assertEquals("""{"#":"v:1","~":true,"name":null,"panelViewId":null,"panel":null}""", patch)
    }

    @Test
    fun aFieldThatChangesKind_dropsTheOtherName() {
        val page = Page()
        page.shown = Inner()
        val (_, at) = write(page, null)

        page.shown = "text"
        val (toText, next) = write(page, at)
        assertEquals("""{"#":"v:1","~":true,"shown":"text","shownViewId":null}""", toText)

        page.shown = Inner()
        val (toScope, _) = write(page, next)
        assertEquals("""{"#":"v:1","~":true,"shownViewId":"c:2","shown":null}""", toScope)
    }

    @Test
    fun aListOfScopes_goesWhole_underItsName() {
        val page = Page()
        val (_, at) = write(page, null)
        page.rows = listOf(Inner())
        val (patch, _) = write(page, at)
        assertEquals("""{"#":"v:1","~":true,"rowsViewIds":["c:2"]}""", patch)
    }

    @Test
    fun aChangeNoFieldSees_sendsTheWholeScopeAgain() {
        val page = Page()
        val (_, at) = write(page, null)
        page.changed()
        val (again, _) = write(page, at)
        assertTrue(again!!.startsWith("""{"#":"v:1","name":"a""""), again)
    }

    @Test
    fun whatTheViewWroteSilently_isNotPatched_sinceTheClientHasIt() {
        val page = Page()
        val (_, at) = write(page, null)
        page.setSilently(page::typed, "what the user typed")
        val (patch, _) = write(page, at)
        assertNull(patch)
    }

    @Test
    fun aChangeAfterTheTickTaken_goesInTheNextWrite() {
        val page = Page()
        val (_, at) = write(page, null)
        page.count = 1
        val (first, next) = write(page, at)
        assertEquals("""{"#":"v:1","~":true,"count":1}""", first)
        page.count = 2
        val (second, _) = write(page, next)
        assertEquals("""{"#":"v:1","~":true,"count":2}""", second)
    }
}
