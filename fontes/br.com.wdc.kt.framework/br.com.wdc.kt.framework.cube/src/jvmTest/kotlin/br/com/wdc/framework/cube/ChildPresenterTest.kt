package br.com.wdc.framework.cube

import br.com.wdc.framework.commons.log.Log
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * A child presenter takes care of a piece of its owner's screen with state of its own: it is made by the owner, lives
 * while the owner keeps it, is released with the owner (its own children first) or earlier, and goes with the undo of
 * a failed navigation that made it.
 */
class ChildPresenterTest {

    class RootScope : Scope() {
        var content: Scope? by prop(null)
    }

    class ScreenScope : Scope() {
        var tab: Scope? by prop(null)
    }

    class TabScope : Scope() {
        var text: String by prop("")
    }

    /** The application of these places: holds the calls off the turn until the test runs them. */
    private class App : CubeApplication(listOf(ROOT, SCREEN, OTHER)) {
        val log = mutableListOf<String>()
        val held = mutableListOf<suspend () -> Unit>()
        val failures = mutableListOf<Throwable>()
        val dialogs = Dialogs<String>(this) { }

        /** Set by a test: the screen lets the tab it leaves go, and changes the shown tab's field outside its scope. */
        var closeTheTabLeft = false
        var changeTheTabsField = false

        override fun startOffTurn(call: suspend () -> Unit) {
            held += call
        }

        override fun alertUnexpectedError(logger: Log, message: String, e: Throwable) {
            failures += e
        }
    }

    private class RootPresenter(app: App) : AbstractCubePresenter<App, RootScope>(app, RootScope()) {
        override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
            intent.setScopeSlot("content") { scope.content = it }
            return true
        }
    }

    /** Shows one tab of two, from the address: each tab a child made the first time it is shown. */
    private class ScreenPresenter(app: App) : AbstractCubePresenter<App, ScreenScope>(app, ScreenScope()) {
        var a: TabPresenter? = null
        var b: TabPresenter? = null
        var failAfterTheTab = false

        override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
            val shown = if (intent.getParameterAsString("tab", "a") == "b") tab("b") else tab("a")
            val left = if (shown === a) b else a
            if (app.closeTheTabLeft && left != null && !left.isReleased) {
                releaseChild(left)
                app.log += (if (left.isReleased) "released" else "alive") + " during the navigation"
            }
            if (app.changeTheTabsField) shown.changed++
            scope.tab = shown.scope
            intent.getScopeSlot("content")!!.setScope(scope)
            if (failAfterTheTab) throw IllegalStateException("the screen failed")
            return true
        }

        fun tab(name: String): TabPresenter {
            if (name == "a") {
                if (a?.isReleased != false) a = TabPresenter(this, "a")
                return a!!
            }
            if (b?.isReleased != false) b = TabPresenter(this, "b")
            return b!!
        }

        fun closeTab(tab: TabPresenter) = releaseChild(tab)

        override fun commitComputedState() {
            app.log += "screen computes"
        }

        override fun release() {
            app.log += "screen-"
        }
    }

    private class TabPresenter(owner: ScreenPresenter, val name: String) :
        ChildPresenter<App, ScreenPresenter, TabScope>(owner, TabScope()) {
        val loaded = mutableListOf<String>()
        val load = delivery<String> { loaded += it }
        val touch = action { scope.text = "touched" }
        val counter = CounterPresenter(this)
        var changed = 0

        override fun commitComputedState() {
            app.log += "$name computes"
        }

        override fun release() {
            app.log += "$name-"
        }
    }

    /** A child of a child. */
    private class CounterPresenter(owner: TabPresenter) : ChildPresenter<App, TabPresenter, EmptyScope>(owner, EmptyScope()) {
        override fun commitComputedState() {
            app.log += "${owner.name}.counter computes"
        }

        override fun release() {
            app.log += "${owner.name}.counter-"
        }
    }

    private companion object {
        val ROOT = CubeTreePlace.root("child-root") { app: App -> RootPresenter(app) }
        val SCREEN = ROOT.child("child-screen") { app: App -> ScreenPresenter(app) }
        val OTHER = ROOT.child("child-other") { app: App -> RootPresenter(app) }
    }

    private suspend fun App.go(tab: String): Boolean = flip(SCREEN, newIntent().apply { setParameter("tab", tab) })

    private val App.screen: ScreenPresenter get() = getPresenter(SCREEN.id) as ScreenPresenter

    // :: Lifecycle

    @Test
    fun aChildIsReleasedWithItsOwner_itsOwnChildrenFirst_byANavigation() = runTest {
        val app = App()
        assertTrue(app.go("a"))
        val tab = app.screen.a!!
        app.log.clear()

        assertTrue(app.flip(OTHER))

        assertEquals(listOf("a.counter-", "a-", "screen-"), app.log)
        assertTrue(tab.isReleased)
        assertTrue(tab.counter.isReleased)
    }

    @Test
    fun aChildIsReleasedWithItsOwner_lastMadeFirst_byTheApplicationsRelease() = runTest {
        val app = App()
        assertTrue(app.go("a"))
        assertTrue(app.go("b"))
        app.log.clear()

        app.release()

        assertEquals(listOf("b.counter-", "b-", "a.counter-", "a-", "screen-"), app.log)
    }

    @Test
    fun theOwnerLetsAChildGo_atOnceOutsideANavigation() = runTest {
        val app = App()
        assertTrue(app.go("a"))
        val screen = app.screen
        val tab = screen.a!!
        app.log.clear()

        app.runAction { screen.closeTab(tab) }

        assertEquals(listOf("a.counter-", "a-"), app.log)
        assertTrue(tab.isReleased)
        assertEquals(emptyList(), screen.children())
    }

    @Test
    fun theOwnerLetsAChildGo_onceTheNavigationIsAccepted_insideOne() = runTest {
        val app = App()
        assertTrue(app.go("a"))
        val a = app.screen.a!!
        app.closeTheTabLeft = true
        app.log.clear()

        assertTrue(app.go("b"))

        assertEquals(listOf("alive during the navigation", "a.counter-", "a-"), app.log)
        assertTrue(a.isReleased)
        assertEquals(listOf<Any?>(app.screen.b), app.screen.children())
    }

    @Test
    fun aChildLetGoInsideAFailedNavigation_staysAlive() = runTest {
        val app = App()
        assertTrue(app.go("a"))
        val screen = app.screen
        val a = screen.a!!
        app.closeTheTabLeft = true
        screen.failAfterTheTab = true

        assertFailsWith<IllegalStateException> { app.go("b") }

        assertFalse(a.isReleased)
        assertEquals(listOf(a), screen.children())
    }

    @Test
    fun aReleasedOwner_takesNoChild() = runTest {
        val app = App()
        assertTrue(app.go("a"))
        val screen = app.screen
        assertTrue(app.flip(OTHER))

        val refused = assertFailsWith<IllegalStateException> { TabPresenter(screen, "late") }
        assertEquals("ScreenPresenter was released: it takes no child TabPresenter", refused.message)
    }

    @Test
    fun aChildOfAnotherOwner_isNotLetGo() = runTest {
        val app = App()
        assertTrue(app.go("a"))
        val screen = app.screen
        val other = ScreenPresenter(app)

        assertFailsWith<IllegalArgumentException> { other.closeTab(screen.a!!) }
        assertFalse(screen.a!!.isReleased)
    }

    // :: Guarding

    @Test
    fun aReleasedChild_runsNothingItBound_andGetsNoAnswer() = runTest {
        val app = App()
        assertTrue(app.go("a"))
        val tab = app.screen.a!!
        app.runAction { tab.load.start { "late answer" } }
        app.runAction { app.screen.closeTab(tab) }

        tab.touch()
        app.held[0]()

        assertEquals("", tab.scope.text)
        assertEquals(emptyList(), tab.loaded)
    }

    @Test
    fun aLiveChild_runsItsActions_andGetsItsAnswers() = runTest {
        val app = App()
        assertTrue(app.go("a"))
        val tab = app.screen.a!!
        app.runAction { tab.load.start { "answer" } }

        tab.touch()
        app.held[0]()

        assertEquals("touched", tab.scope.text)
        assertEquals(listOf("answer"), tab.loaded)
    }

    @Test
    fun aReleasedChild_hasItsDialogsTakenAway() = runTest {
        val app = App()
        assertTrue(app.go("a"))
        val screen = app.screen
        val tab = screen.a!!
        val answers = mutableListOf<Boolean>()
        app.runAction { app.dialogs.confirm(tab, "sure?") { answers += it } }
        assertEquals(1, app.dialogs.size)

        app.runAction { screen.closeTab(tab) }

        assertEquals(0, app.dialogs.size)
        assertNull(app.dialogs.current)
        assertEquals(emptyList(), answers)
    }

    // :: A failed navigation

    @Test
    fun aFailedNavigation_releasesTheChildrenItMade_andKeepsTheOthers() = runTest {
        val app = App()
        assertTrue(app.go("a"))
        val screen = app.screen
        val a = screen.a!!
        screen.failAfterTheTab = true
        app.log.clear()

        assertFailsWith<IllegalStateException> { app.go("b") }

        assertEquals(listOf("b.counter-", "b-"), app.log)
        assertTrue(screen.b!!.isReleased)
        assertFalse(a.isReleased)
        assertEquals(listOf(a), screen.children())
        assertSame(a.scope, screen.scope.tab, "the tab shown comes back")

        screen.failAfterTheTab = false
        assertTrue(app.go("b"))
        assertFalse(screen.b!!.isReleased, "the owner makes it again")
        assertEquals(listOf(a, screen.b!!), screen.children())
    }

    @Test
    fun theUndoProbe_findsTheChildrenAsTheyWere() = runTest {
        val app = App()
        val probe = UndoProbe.install(app)

        assertTrue(app.go("a"))
        assertTrue(app.go("b"))
        assertTrue(app.go("a"))

        assertEquals(emptyList(), probe.differences)
        assertEquals(listOf(app.screen.a!!, app.screen.b!!), app.screen.children())
        probe.assertUndoable()
    }

    @Test
    fun theUndoProbe_reportsAChildsOwnStateChangedOutsideItsScope() = runTest {
        val app = App()
        val probe = UndoProbe.install(app)
        assertTrue(app.go("a"))
        app.changeTheTabsField = true

        assertTrue(app.go("a"))

        assertEquals(1, probe.differences.size)
        assertTrue("TabPresenter[0].changed" in probe.differences[0], probe.differences[0])
    }

    // :: Derived state

    @Test
    fun theChildrenCompute_beforeTheirOwner_eachWithItsOwnChildrenFirst() = runTest {
        val app = App()
        assertTrue(app.go("a"))
        assertTrue(app.go("b"))
        app.log.clear()

        app.commitComputedState()

        assertEquals(listOf("a.counter computes", "a computes", "b.counter computes", "b computes", "screen computes"), app.log)
    }
}
