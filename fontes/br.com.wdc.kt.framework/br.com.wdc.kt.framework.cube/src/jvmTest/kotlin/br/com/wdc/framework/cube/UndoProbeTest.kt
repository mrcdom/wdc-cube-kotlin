package br.com.wdc.framework.cube

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The undo probe tries each navigation, undoes it, and reports what did not come back as it was. */
class UndoProbeTest {

    class RootScope : Scope() {
        var content: Scope? by field(null)
    }

    /** A struct: plain fields, changed in place when a rule is broken. */
    class Holder(var text: String)

    class PageScope : Scope() {
        var shown: String by field("")
        var holder: Holder by field(Holder(""))
        var notice: String? by keptField(null)
    }

    private class App : CubeApplication(listOf(PAGE)), PresenterBase {
        override val app: CubeApplication get() = this
        override val scope = RootScope()
        override fun commitComputedState() = super<CubeApplication>.commitComputedState()
        override fun release() = super<CubeApplication>.release()

        /** The rules a page breaks, when set. */
        var privateField = false
        var inPlace = false
        var navigations = 0

        override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
            // a method reference made again at each navigation
            intent.setScopeSlot("slot") { scope.content = it }
            return true
        }
    }

    private class Page(app: App) : AbstractCubePresenter<App, PageScope>(app, PageScope()) {
        private var lastShown = ""

        override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
            app.navigations++
            val page = intent.getParameterAsString("p", "")!!
            scope.shown = page
            scope.notice = "about $page"
            if (app.privateField) lastShown = page
            if (app.inPlace) scope.holder.text = page
            intent.getScopeSlot("slot")!!.setScope(scope)
            return true
        }

        val shownLast: String get() = lastShown
    }

    private companion object {
        val PAGE = CubeTreePlace.ROOT.child("probe-page") { app: App -> Page(app) }
    }

    private suspend fun App.go(page: String): Boolean = flip(PAGE, CubeIntent().apply { setParameter("p", page) })

    private val App.page: Page get() = getPresenter(PAGE.id) as Page

    @Test
    fun aPresenterThatKeepsItsStateInFields_isUndoneExactly_andTheNavigationStillRuns() = runTest {
        val app = App()
        val probe = UndoProbe.install(app)

        assertTrue(app.go("a"))
        assertTrue(app.go("b"))

        assertEquals(emptyList(), probe.differences)
        assertEquals(2, probe.navigationsProbed)
        assertEquals(4, app.navigations, "tried, then run")
        assertEquals("b", app.page.scope.shown)
        assertEquals("about b", app.page.scope.notice, "a kept field is left as the trial set it, and is not a difference")
        probe.assertUndoable()
    }

    @Test
    fun aPrivateFieldChangedByAReusedPresenter_isReported() = runTest {
        val app = App()
        app.privateField = true
        val probe = UndoProbe.install(app)

        app.go("a")
        app.go("b")

        assertEquals(1, probe.differences.size, probe.differences.toString())
        val difference = probe.differences.single()
        assertTrue(difference.startsWith("to probe-page: Page(${PAGE.id}).lastShown: a -> b"), difference)
        assertEquals("b", app.page.shownLast, "the real navigation set it too")
        assertFailsWith<AssertionError> { probe.assertUndoable() }
    }

    @Test
    fun aValueChangedInPlaceInsideAField_isReported() = runTest {
        val app = App()
        app.inPlace = true
        val probe = UndoProbe.install(app)

        app.go("a")
        app.go("b")

        assertEquals(1, probe.differences.size, probe.differences.toString())
        assertTrue(probe.differences.single().endsWith("holder.text: a -> b"), probe.differences.single())
    }

    @Test
    fun anUninstalledProbe_triesNothing() = runTest {
        val app = App()
        val probe = UndoProbe.install(app)
        probe.uninstall()

        app.go("a")

        assertEquals(0, probe.navigationsProbed)
        assertEquals(1, app.navigations)
    }

    @Test
    fun aCollectionInAField_cannotBeChangedInPlace() {
        val scope = PageScopeWithLines()
        scope.lines = mutableListOf("a")

        // Kotlin refuses the cast to a mutable type; Java code, which has no read-only types, is refused the change
        assertFalse(scope.lines is MutableList<*> || scope.tags is MutableSet<*> || scope.counts is MutableMap<*, *>)
        @Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN", "UNCHECKED_CAST")
        assertFailsWith<UnsupportedOperationException> { (scope.lines as java.util.List<String>).add("c") }
        @Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN", "UNCHECKED_CAST")
        assertFailsWith<UnsupportedOperationException> { (scope.tags as java.util.Set<String>).add("c") }
        @Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN", "UNCHECKED_CAST")
        assertFailsWith<UnsupportedOperationException> { (scope.counts as java.util.Map<String, Int>).put("c", 1) }
        @Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN", "UNCHECKED_CAST")
        assertFailsWith<UnsupportedOperationException> { (scope.tags as java.util.Set<String>).iterator().remove() }
        assertEquals(listOf("a"), scope.lines)
    }

    class PageScopeWithLines : Scope() {
        var lines: List<String> by field(emptyList())
        var tags: Set<String> by field(setOf("x", "y"))
        var counts: Map<String, Int> by field(mapOf("x" to 1, "y" to 2))
    }
}
