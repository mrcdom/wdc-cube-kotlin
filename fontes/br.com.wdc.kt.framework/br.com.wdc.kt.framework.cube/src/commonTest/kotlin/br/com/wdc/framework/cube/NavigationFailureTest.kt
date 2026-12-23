package br.com.wdc.framework.cube

import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * What a navigation that fails leaves behind: the composition from before it, exactly — the scope fields it changed
 * given back, nothing it created alive, no presenter's rules run again on the way back — and the way free for the
 * next navigation.
 */
class NavigationFailureTest {

    /** The application's own scope: where the first level shows, and how many times it was asked to repaint. */
    class RootScope : Scope() {
        var content: Scope? by prop(null)
        var repaints = 0

        init {
            setUpdater { repaints++ }
        }
    }

    /** A row of the guard's list, and the detail it holds. */
    class RowScope(name: String) : Scope() {
        var name: String by prop(name)
        var detail: RowScope? by prop(null)
    }

    /** The guard's scope: what it shows changes with each navigation through it. */
    class GuardScope : Scope() {
        var visits: Int by prop(0)
        var label: String by prop("")
        var rows: List<RowScope> by scopes()
        var repaints = 0

        /** Whether asking it to repaint fails: a field given back to it fails then. */
        var repaintFails = false

        init {
            setUpdater {
                repaints++
                if (repaintFails) throw IllegalStateException("repaint failed")
            }
        }
    }

    private class App : CubeApplication(listOf(ROOT, GUARD, INSIDE, BROKEN, OUTSIDE, LOOP, DETOUR, TO_BROKEN, ROWS_BROKEN)) {
        val scope = RootScope()

        /** Another application, whose scope the broken place changes while this one navigates. */
        var other: App? = null

        /** Whether the broken place changes the guard's label and changes it back before it fails. */
        var flickerLabel = false

        /** Whether the broken place takes the root's content away before it fails. */
        var clearsRoot = false

        /** Whether the broken place renames the guard and makes its repaints fail before it fails. */
        var guardRepaintBreaks = false

        /** Whether releasing the broken place changes the guard's label. */
        var releaseTouchesGuard = false

        /** Whether writing the history fails. */
        var historyFails = false

        override fun updateHistory() {
            if (historyFails) throw IllegalStateException("history failed")
        }

        val log = mutableListOf<String>()

        /** Once locked, the guard sends whoever goes through it to the outside. */
        var locked = false

        /** What the broken place throws; it locks the application first when [breakingLocks]. */
        var breakage: Throwable = IllegalStateException("broken failed")
        var breakingLocks = false

        /** The outside fails too. */
        var outsideFails = false

        /** Where the guard sends whoever it does not let through. */
        var wayOut: CubeTreePlace = OUTSIDE

        val place: String? get() = newIntent().place?.name
    }

    private class Guard(app: App) : AbstractCubePresenter<App, GuardScope>(app, GuardScope()) {

        override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
            if (app.locked) {
                app.log += "guard sends outside: ${app.flip(place = app.wayOut, intent = intent)}"
                return false
            }
            scope.visits++
            app.scope.content = scope
            return true
        }

        override fun release() {
            app.log += "guard released"
        }
    }

    private class Plain(app: App, private val name: String) : AbstractCubePresenter<App, EmptyScope>(app, EmptyScope()) {
        override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
            when (name) {
                "broken" -> {
                    app.other?.scope?.content = EmptyScope()
                    if (app.clearsRoot) app.scope.content = null
                    // a field changed and changed back: given back the value it has, it asks for no repaint
                    if (app.flickerLabel) {
                        val guard = app.getPresenter(GUARD.id) as Guard
                        val label = guard.scope.label
                        guard.scope.label = "$label, flickering"
                        guard.scope.label = label
                    }
                    if (app.guardRepaintBreaks) {
                        val guard = app.getPresenter(GUARD.id) as Guard
                        guard.scope.label = "broken"
                        guard.scope.repaintFails = true
                    }
                    if (app.breakingLocks) app.locked = true
                    throw app.breakage
                }
                "outside" -> if (app.outsideFails) throw IllegalStateException("outside failed")
                "loop" -> app.flip(place = LOOP, intent = intent)
                "detour" -> {
                    app.flip(place = OUTSIDE, intent = intent)
                    return false
                }
                // goes on to the broken place, through the guard again: a redirect inside the guard's area
                "to-broken" -> {
                    app.flip(place = BROKEN, intent = intent)
                    return false
                }
                // changes the guard's rows and a row's detail, deep in the scopes, then fails
                "rows-broken" -> {
                    val guard = app.getPresenter(GUARD.id) as Guard
                    guard.scope.rows.first().name = "renamed"
                    guard.scope.rows.first().detail?.name = "detail renamed"
                    guard.scope.rows = listOf(RowScope("new row"))
                    throw IllegalStateException("rows broken")
                }
            }
            return true
        }

        override fun release() {
            app.log += "$name released"
            if (name == "broken" && app.releaseTouchesGuard) (app.getPresenter(GUARD.id) as Guard).scope.label = "released"
        }
    }

    private companion object {
        val ROOT = CubeTreePlace.root("failure") { app: App -> TestRoot(app, app.scope) }
        val GUARD = ROOT.child("failure-guard") { app: App -> Guard(app) }
        val INSIDE = GUARD.child("failure-inside") { app: App ->
            Plain(
                app = app,
                name = "inside",
            )
        }
        val BROKEN = GUARD.child("failure-broken") { app: App ->
            Plain(
                app = app,
                name = "broken",
            )
        }
        val OUTSIDE = ROOT.child("failure-outside") { app: App ->
            Plain(
                app = app,
                name = "outside",
            )
        }
        val LOOP = ROOT.child("failure-loop") { app: App ->
            Plain(
                app = app,
                name = "loop",
            )
        }
        val TO_BROKEN = GUARD.child("failure-to-broken") { app: App ->
            Plain(
                app = app,
                name = "to-broken",
            )
        }
        val ROWS_BROKEN = GUARD.child("failure-rows-broken") { app: App ->
            Plain(
                app = app,
                name = "rows-broken",
            )
        }
        val DETOUR = ROOT.child("failure-detour") { app: App ->
            Plain(
                app = app,
                name = "detour",
            )
        }
    }

    private val App.guard: Guard get() = getPresenter(GUARD.id) as Guard

    @Test
    fun aFailedNavigation_isUndone_withoutRunningAnyPresenterAgain() = runTest {
        val app = App()
        assertTrue(app.flip(INSIDE))
        // the guard would now send whoever goes through it outside: on the way back it must not be asked
        app.breakingLocks = true

        val failure = withTimeout(2000) { assertFailsWith<IllegalStateException> { app.flip(BROKEN) } }

        assertEquals("broken failed", failure.message)
        assertEquals(listOf("broken released"), app.log)
        assertEquals("failure-inside", app.place)
        assertNotNull(app.getPresenter(INSIDE.id))
        assertSame(app.guard.scope, app.scope.content)

        app.locked = false
        app.breakingLocks = false
        assertTrue(withTimeout(2000) { app.flip(INSIDE) })
    }

    @Test
    fun theScopeOfAReusedPresenter_getsItsValuesBack_andIsRedrawn() = runTest {
        val app = App()
        assertTrue(app.flip(INSIDE))
        val guard = app.guard
        assertEquals(1, guard.scope.visits)
        guard.scope.label = "inside"
        val repaints = guard.scope.repaints

        assertFailsWith<IllegalStateException> { app.flip(BROKEN) }

        // the failed navigation went through the guard (visits 2) and is undone
        assertSame(guard, app.guard)
        assertEquals(1, guard.scope.visits)
        // a field the navigation did not touch keeps what it had
        assertEquals("inside", guard.scope.label)
        // once for the change the navigation made, once for the value given back
        assertEquals(repaints + 2, guard.scope.repaints)
    }

    @Test
    fun aFailureAfterARedirect_goesBackToBeforeTheFirstNavigationOfTheChain() = runTest {
        val app = App()
        assertTrue(app.flip(INSIDE))
        assertEquals(1, app.guard.scope.visits)

        // through the guard (visits 2), redirected to the broken place through the guard again (visits 3), failing
        val failure = assertFailsWith<IllegalStateException> { app.flip(TO_BROKEN) }

        assertEquals("broken failed", failure.message)
        assertEquals(1, app.guard.scope.visits)
        assertEquals("failure-inside", app.place)
        assertNull(app.getPresenter(TO_BROKEN.id))
        assertNull(app.getPresenter(BROKEN.id))
    }

    @Test
    fun theScopesInsideAScope_theRowsIncluded_getTheirValuesBack() = runTest {
        val app = App()
        assertTrue(app.flip(INSIDE))
        val row = RowScope("first").apply { detail = RowScope("detail") }
        app.guard.scope.rows = listOf(row)

        assertFailsWith<IllegalStateException> { app.flip(ROWS_BROKEN) }

        assertEquals(listOf(row), app.guard.scope.rows)
        assertEquals("first", row.name)
        assertEquals("detail", row.detail!!.name)
    }

    @Test
    fun aFieldGoesToItsOwnApplicationsNavigation_aChangeToAnotherIsNotUndone() = runTest {
        val other = App()
        val app = App()
        app.other = other
        assertTrue(app.flip(INSIDE))

        assertFailsWith<IllegalStateException> { app.flip(BROKEN) }

        // the other application's scope, changed while this one navigated, keeps the change
        assertNotNull(other.scope.content)
        // and no navigation is left to keep a journal
        assertNull(app.navigation)
        assertNull(other.navigation)
    }

    @Test
    fun aValueGivenBackEqualToTheCurrentOne_asksForNoRedraw() = runTest {
        val app = App()
        assertTrue(app.flip(INSIDE))
        val rootRepaints = app.scope.repaints

        assertFailsWith<IllegalStateException> { app.flip(BROKEN) }

        // the guard put its own scope in the root's content again: the same value, so nothing to draw there
        assertSame(app.guard.scope, app.scope.content)
        assertEquals(rootRepaints, app.scope.repaints)
    }

    @Test
    fun aFieldChangedAndChangedBack_givenBackTheValueItHas_asksForNoRepaint() = runTest {
        val app = App()
        assertTrue(app.flip(INSIDE))
        app.guard.scope.label = "inside"
        val before = app.guard.scope.repaints
        app.flickerLabel = true

        assertFailsWith<IllegalStateException> { app.flip(BROKEN) }

        // during the navigation: visits (1), the label out and back (2); the undo: visits (1), the label none
        assertEquals("inside", app.guard.scope.label)
        assertEquals(1, app.guard.scope.visits)
        assertEquals(before + 4, app.guard.scope.repaints)
    }

    @Test
    fun theRootsScope_getsItsValuesBack() = runTest {
        val app = App()
        assertTrue(app.flip(INSIDE))
        app.clearsRoot = true

        assertFailsWith<IllegalStateException> { app.flip(BROKEN) }

        assertSame(app.guard.scope, app.scope.content)
    }

    @Test
    fun whatTheReleaseOfACreatedPresenterChanges_isUndoneToo() = runTest {
        val app = App()
        assertTrue(app.flip(INSIDE))
        app.guard.scope.label = "inside"
        app.releaseTouchesGuard = true

        assertFailsWith<IllegalStateException> { app.flip(BROKEN) }

        assertEquals(listOf("broken released"), app.log)
        assertEquals("inside", app.guard.scope.label)
    }

    @Test
    fun aFailureAfterTheCommitStarted_leavesTheNewComposition_andTheWayFree() = runTest {
        val app = App()
        assertTrue(app.flip(INSIDE))
        app.historyFails = true

        val failure = assertFailsWith<IllegalStateException> { app.flip(OUTSIDE) }

        // the navigation went through: what failed after it is thrown, and nothing is undone
        assertEquals("history failed", failure.message)
        assertEquals("failure-outside", app.place)
        assertNotNull(app.getPresenter(OUTSIDE.id))
        assertNull(app.getPresenter(GUARD.id))
        assertEquals(listOf("inside released", "guard released"), app.log)
        assertNull(app.navigation)

        app.historyFails = false
        assertTrue(withTimeout(1000) { app.flip(INSIDE) })
    }

    @Test
    fun afterANavigationThatWentThrough_nothingIsLeftToUndo() = runTest {
        val app = App()
        assertTrue(app.flip(INSIDE))
        assertTrue(app.flip(INSIDE))
        assertEquals(2, app.guard.scope.visits)

        assertFailsWith<IllegalStateException> { app.flip(BROKEN) }

        // back to what the last navigation that went through left, not to before it
        assertEquals(2, app.guard.scope.visits)
    }

    @Test
    fun aNavigationThatFailsWithAnError_isUndone_andLeavesTheWayFree() = runTest {
        val app = App()
        assertTrue(app.flip(INSIDE))
        val error = NotImplementedError("broken is not there yet")
        app.breakage = error

        val failure = assertFailsWith<NotImplementedError> { app.flip(BROKEN) }

        assertSame(error, failure)
        assertEquals(listOf("broken released"), app.log)
        assertEquals("failure-inside", app.place)
        assertNull(app.getPresenter(BROKEN.id))
        assertTrue(withTimeout(1000) { app.flip(OUTSIDE) })
    }

    @Test
    fun redirectsWithoutEnd_failTheNavigation_releaseWhatItCreated_andLeaveTheWayFree() = runTest {
        val app = App()
        assertTrue(app.flip(INSIDE))

        val failure = assertFailsWith<IllegalStateException> { app.flip(LOOP) }

        assertEquals("Navigation recursion detected", failure.message)
        assertEquals(listOf("loop released"), app.log)
        assertEquals("failure-inside", app.place)
        // the composition from before the first of the redirects
        assertSame(app.guard.scope, app.scope.content)
        assertEquals(1, app.guard.scope.visits)
        assertNull(app.getPresenter(LOOP.id))
        assertFalse(app.locked)
        assertTrue(withTimeout(1000) { app.flip(OUTSIDE) })
    }

    @Test
    fun aHistoryThatFailsOnTheWayBack_staysWithTheFailure_andLeavesTheWayFree() = runTest {
        val app = App()
        assertTrue(app.flip(INSIDE))
        app.historyFails = true

        val failure = withTimeout(2000) { assertFailsWith<IllegalStateException> { app.flip(BROKEN) } }

        // the navigation's own failure reaches the caller, with the history's kept beside it
        assertEquals("broken failed", failure.message)
        assertTrue(failure.suppressedExceptions.any { it.message == "history failed" })
        assertEquals(1, app.guard.scope.visits)
        app.historyFails = false
        assertTrue(withTimeout(2000) { app.flip(INSIDE) })
    }

    @Test
    fun aFieldThatFailsAsItIsGivenBack_doesNotStopTheOthers() = runTest {
        val app = App()
        assertTrue(app.flip(INSIDE))
        val guard = app.guard
        guard.scope.label = "inside"
        app.clearsRoot = true
        app.guardRepaintBreaks = true

        val failure = withTimeout(2000) { assertFailsWith<IllegalStateException> { app.flip(BROKEN) } }

        assertEquals("broken failed", failure.message)
        assertTrue(failure.suppressedExceptions.any { it.message == "repaint failed" })
        // the guard's fields failed to repaint as they were given back, after them the root's content came back
        assertEquals("inside", guard.scope.label)
        assertEquals(1, guard.scope.visits)
        assertSame(guard.scope, app.scope.content)
        guard.scope.repaintFails = false
        app.guardRepaintBreaks = false
        assertTrue(withTimeout(2000) { app.flip(INSIDE) })
    }
}
