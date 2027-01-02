package br.com.wdc.framework.cube

import br.com.wdc.framework.commons.log.Log
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest

/** The undo probe tries each navigation, undoes it, and reports what did not come back as it was. */
class UndoProbeTest {

    class RootScope : Scope() {
        var content: Scope? by prop(null)
    }

    /** A struct: plain fields, changed in place when a rule is broken. */
    class Holder(var text: String)

    class PageScope : Scope() {
        var shown: String by prop("")
        var holder: Holder by prop(Holder(""))
        var notice: String? by keptProp(null)
    }

    private class App : CubeApplication(listOf(ROOT, PAGE)) {
        val scope = RootScope()

        /** The rules a page breaks, when set. */
        var privateField = false
        var inPlace = false
        var swapsCallback = false
        var loads = false
        var makesAChild = false
        var navigations = 0

        /** The page that leads to another, in an action of its own inside `applyParameters`. */
        var redirectsFrom: String? = null

        /** Run by the page named, at the end of its applyParameters. */
        val onArrive = mutableMapOf<String, suspend (Page) -> Unit>()
        val alerts = mutableListOf<String>()

        override fun alertUnexpectedError(logger: Log, message: String, e: Throwable) {
            alerts += "$message: ${e.message}"
        }

        /** For each address published, whether it takes the place of the current entry. */
        val published = mutableListOf<Boolean>()

        override fun updateHistory() {
            published += takeHistoryReplace()
        }

        /** When set, the page waits for it in applyParameters. */
        var gate: kotlinx.coroutines.CompletableDeferred<Unit>? = null
    }

    private class Part(owner: Page) : ChildPresenter<App, Page, EmptyScope>(owner, EmptyScope())

    private class Page(app: App) : AbstractCubePresenter<App, PageScope>(app, PageScope()) {
        private var lastShown = ""

        /** What the page keeps for itself, which a failed navigation takes back. */
        private var keptShown: String by state("")

        private val load = delivery<String> {}

        private var part: Part? by state(null)

        /** Made again at each navigation when [App.swapsCallback]: the same class of lambda, with another page in it. */
        private var onShow: () -> Unit = {}

        override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
            app.navigations++
            app.gate?.await()
            val page = intent.getParameterAsString("p", "")!!
            scope.shown = page
            keptShown = page
            scope.notice = "about $page"
            if (app.privateField) lastShown = page
            if (app.inPlace) scope.holder.text = page
            if (app.swapsCallback) onShow = { lastShown = page }
            if (app.loads) load.start { page }
            if (app.makesAChild) part = Part(this)
            intent.getScopeSlot("slot")!!.setScope(scope)
            if (page == app.redirectsFrom) onRedirect()
            app.onArrive[page]?.invoke(this)
            return true
        }

        val onNothing = action {}

        private val onRedirect = action { app.go("redirected") }

        val shownLast: String get() = lastShown

        fun show() = onShow()
    }

    private companion object {
        suspend fun App.go(page: String): Boolean = flip(PAGE, CubeIntent().apply { setParameter("p", page) })

        val ROOT = CubePlace.root("probe") { app: App ->
            TestRoot(app, app.scope) { intent, _, _ ->
                // a method reference made again at each navigation
                intent.setScopeSlot("slot") { app.scope.content = it }
                true
            }
        }
        val PAGE = ROOT.child("probe-page") { app: App -> Page(app) }
    }

    private val App.page: Page get() = getPresenter(PAGE.id) as Page

    @Test
    fun aRequestThatWaitsWhileATrialRuns_goesOnAfterTheNavigationThatFollowsIt() = runTest {
        val app = App()
        UndoProbe.install(app)
        assertTrue(app.go("a"))

        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        app.gate = gate
        var first: Boolean? = null
        var second: Boolean? = null
        launch { first = app.go("b") } // its trial holds the slot, waiting at the gate
        testScheduler.runCurrent()
        launch { second = app.go("c") } // asked from outside: waits for the slot
        testScheduler.runCurrent()
        app.gate = null
        gate.complete(Unit)
        testScheduler.advanceUntilIdle()

        assertEquals(true, first)
        assertEquals(true, second, "the waiting request goes on after the navigation that follows the trial")
        assertEquals("c", app.page.scope.shown)
    }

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
    fun aRedirectMadeByAnActionInsideTheNavigation_isTried_withNoFailureToldAndNothingPublished() = runTest {
        val plain = App().apply { redirectsFrom = "a" }
        val probed = App().apply { redirectsFrom = "a" }
        UndoProbe.install(probed)

        plain.go("a")
        probed.go("a")

        assertEquals("redirected", probed.page.scope.shown)
        assertEquals(emptyList(), probed.alerts)
        assertEquals(plain.published, probed.published)
    }

    @Test
    fun anActionOfTheNavigationARedirectTookThePlaceOf_publishesNothingWhileTheRedirectRuns() = runTest {
        val app = App()
        val redirectRuns = CompletableDeferred<Unit>()
        val actionEnded = CompletableDeferred<Unit>()
        app.onArrive["a"] = { page ->
            coroutineScope {
                launch {
                    redirectRuns.await()
                    page.onNothing()
                    actionEnded.complete(Unit)
                }
                app.go("b")
            }
        }
        var publishedMeanwhile = -1
        app.onArrive["b"] = {
            redirectRuns.complete(Unit)
            actionEnded.await()
            publishedMeanwhile = app.published.size
        }

        app.go("a")

        assertEquals(0, publishedMeanwhile)
        assertEquals(1, app.published.size)
    }

    @Test
    fun aNavigationAfterARedirectThatFailed_isPartOfTheTrialToo() = runTest {
        val app = App()
        app.onArrive["a"] = {
            try {
                app.go("broken")
            } catch (_: IllegalStateException) {
                app.go("b")
            }
        }
        app.onArrive["broken"] = { error("broken") }
        UndoProbe.install(app)
        val accepted = mutableListOf<String>()
        app.whenNavigationAccepted { accepted += app.page.scope.shown }

        app.go("a")

        assertEquals(listOf("b"), accepted, "the trial accepted nothing")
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
    fun aLambdaReplacedByAnotherOfTheSameClass_isReported() = runTest {
        val app = App()
        app.swapsCallback = true
        val probe = UndoProbe.install(app)

        app.go("a")
        app.go("b")

        // what the new lambda captured is not what the old one did: the trial left it behind
        assertEquals(1, probe.differences.size, probe.differences.toString())
        assertTrue(probe.differences.single().contains(".onShow."), probe.differences.single())
        app.page.show()
        assertEquals("b", app.page.shownLast)
    }

    @Test
    fun aReusedPresenterThatLoads_orMakesItsFirstChild_showsNoDifference() = runTest {
        val app = App()
        app.go("a")
        val probe = UndoProbe.install(app)

        app.loads = true
        app.go("b")
        app.makesAChild = true
        app.go("c")

        assertEquals(emptyList(), probe.differences)
        assertEquals(1, app.page.children().size, "the real navigation made it")
    }

    @Test
    fun aNavigationCancelledInItsTrial_takesTheMarkOfTheHistory_asWithoutAProbe() = runTest {
        for (probed in listOf(false, true)) {
            val app = App()
            app.go("a")
            if (probed) UndoProbe.install(app)
            app.published.clear()
            app.gate = kotlinx.coroutines.CompletableDeferred()

            app.replaceHistoryEntry()
            val cancelled = launch { app.go("b") }
            testScheduler.runCurrent()
            cancelled.cancel()
            testScheduler.runCurrent()

            assertEquals(listOf(true), app.published, "probed: $probed")
            app.gate = null
            app.go("c")
            assertEquals(listOf(true, false), app.published, "a new entry for the next one, probed: $probed")
        }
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
        var lines: List<String> by prop(emptyList())
        var tags: Set<String> by prop(setOf("x", "y"))
        var counts: Map<String, Int> by prop(mapOf("x" to 1, "y" to 2))
    }

    @Test
    fun theTrialAlone_failsANavigationAtItsLastMoment_andLeavesTheScreenAsItWas() = runTest {
        val app = App()
        val probe = UndoProbe.install(app)
        app.go("a")
        val published = app.published.size

        app.runAction { probe.beforeNavigation(PAGE, CubeIntent().apply { setParameter("p", "b") }) }

        assertEquals("a", app.page.scope.shown)
        assertEquals(published, app.published.size)
        assertEquals(2, probe.navigationsProbed)
        probe.assertUndoable()
    }

    @Test
    fun aRequestThatWaitsWhileATrialAloneRuns_givesUpWithIt() = runTest {
        val app = App()
        val probe = UndoProbe.install(app)
        app.go("a")
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        app.gate = gate
        val trial = launch { probe.beforeNavigation(PAGE, CubeIntent().apply { setParameter("p", "b") }) }
        testScheduler.runCurrent()
        var waited: Boolean? = null
        val waiting = launch { waited = app.go("c") }
        testScheduler.runCurrent()
        app.gate = null
        gate.complete(Unit)
        trial.join()
        testScheduler.advanceUntilIdle()
        val ended = waiting.isCompleted
        waiting.cancel()

        assertTrue(ended, "nobody is left waiting")
        assertEquals(false, waited)
        assertTrue(app.go("d"))
    }
}
