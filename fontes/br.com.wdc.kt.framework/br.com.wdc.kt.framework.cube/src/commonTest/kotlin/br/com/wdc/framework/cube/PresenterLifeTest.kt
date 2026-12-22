package br.com.wdc.framework.cube

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * What the application does with the presenters alive: asks each for its derived fields, puts them back when a
 * navigation fails, releases them with itself, and runs one navigation at a time.
 */
class PresenterLifeTest {

    private class App : CubeApplication(listOf(ROOT, OUTER, INNER, OTHER)) {
        val log = mutableListOf<String>()

        /** The presenters whose `applyParameters` fails. */
        var failing: Set<String> = emptySet()

        /** The presenter whose derived fields cannot be computed, and the one that fails when released. */
        var brokenComputing: String? = null
        var brokenRelease: String? = null

        /** A presenter with a gate waits for it in `applyParameters`, as one that loads its data does. */
        val gates = mutableMapOf<String, CompletableDeferred<Unit>>()

        /** The places each presenter found alive in the application while it was being released. */
        val seenAtRelease = mutableMapOf<String, List<String>>()
    }

    private class Step(app: App, private val name: String) : AbstractCubePresenter<App, EmptyScope>(app, EmptyScope()) {

        override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
            app.log += "$name applied: place=${intent.place?.placeName} deepest=$deepest"
            app.gates[name]?.await()
            if (name in app.failing) throw IllegalStateException("$name failed")
            return true
        }

        override fun commitComputedState() {
            app.log += "$name computes"
            if (app.brokenComputing == name) throw IllegalStateException("$name cannot compute")
            app.log += "$name computed"
        }

        override fun release() {
            app.log += "$name released"
            app.seenAtRelease[name] = listOf(OUTER, INNER, OTHER).filter { app.getPresenter(it.id) != null }.map { it.placeName }
            if (app.brokenRelease == name) throw IllegalStateException("$name cannot be released")
        }
    }

    private companion object {
        val ROOT = CubeTreePlace.root("life") { app: App -> TestRoot(app) }
        val OUTER = ROOT.child("life-outer") { app: App ->
            Step(
                app = app,
                name = "outer",
            )
        }
        val INNER = OUTER.child("life-inner") { app: App ->
            Step(
                app = app,
                name = "inner",
            )
        }
        val OTHER = ROOT.child("life-other") { app: App ->
            Step(
                app = app,
                name = "other",
            )
        }
    }

    @Test
    fun theDerivedFields_areAskedOfEveryLivePresenter_evenWhenOneOfThemFails() = runTest {
        val app = App()
        assertTrue(app.flip(INNER))
        app.log.clear()
        app.brokenComputing = "outer"

        app.commitComputedState()

        assertEquals(setOf("outer computes", "inner computes", "inner computed"), app.log.toSet())
    }

    @Test
    fun releasingTheApplication_releasesItsPresenters_leavesFirst_evenWhenOneOfThemFails() = runTest {
        val app = App()
        assertTrue(app.flip(INNER))
        app.log.clear()
        app.brokenRelease = "inner"

        app.release()

        assertEquals(listOf("inner released", "outer released"), app.log)
        assertNull(app.getPresenter(INNER.id))
        assertNull(app.getPresenter(OUTER.id))
    }

    @Test
    fun aNavigationThatFails_keepsThePresentersThatWereThere_withoutApplyingThemAgain() = runTest {
        val app = App()
        assertTrue(app.flip(INNER))
        app.log.clear()
        app.failing = setOf("other")

        val failure = assertFailsWith<IllegalStateException> { app.flip(OTHER) }

        assertEquals("other failed", failure.message)
        assertEquals(
            listOf(
                // each step finds its own place in the intent
                "other applied: place=life-other deepest=true",
                // on the way back no presenter is applied again: only what the navigation created is released
                "other released",
            ),
            app.log,
        )
        assertNotNull(app.getPresenter(OUTER.id))
        assertNotNull(app.getPresenter(INNER.id))
        assertNull(app.getPresenter(OTHER.id))
    }

    @Test
    fun aRequestThatWaitedItsTurn_isTheNavigationInProgress_soTheNextOneWaitsForIt() = runTest {
        val app = App()
        val outerGate = CompletableDeferred<Unit>()
        val otherGate = CompletableDeferred<Unit>()
        app.gates["outer"] = outerGate
        app.gates["other"] = otherGate

        // the first stops in its presenter; the second waits for it
        launch { app.flip(OUTER) }
        runCurrent()
        launch { app.flip(OTHER) }
        runCurrent()
        assertEquals(listOf("outer applied: place=life-outer deepest=true"), app.log)

        // the first ends: the second takes its turn, and stops in its presenter
        outerGate.complete(Unit)
        runCurrent()
        assertEquals("other applied: place=life-other deepest=true", app.log.last())
        app.log.clear()

        val third = async { app.flip(INNER) }
        runCurrent()
        assertEquals(emptyList(), app.log, "the third does not run alongside the second")

        otherGate.complete(Unit)
        runCurrent()
        assertTrue(third.await())
        assertNotNull(app.getPresenter(INNER.id))
        assertNull(app.getPresenter(OTHER.id))
    }

    @Test
    fun aPresenterLetGo_isReleased_whetherByANavigation_aFailedOne_orTheApplication() = runTest {
        val app = App()
        assertTrue(app.flip(INNER))
        val outer = app.getPresenter(OUTER.id) as AbstractPresenter<*, *>
        val inner = app.getPresenter(INNER.id) as AbstractPresenter<*, *>
        assertFalse(outer.isReleased)
        assertFalse(inner.isReleased)

        // left out by a navigation
        assertTrue(app.flip(OUTER))
        assertFalse(outer.isReleased, "kept: it is on the new path")
        assertTrue(inner.isReleased)

        // made by a navigation that fails
        app.failing = setOf("other")
        var made: AbstractPresenter<*, *>? = null
        app.onPresenterReleased { made = it as AbstractPresenter<*, *> }
        assertFailsWith<IllegalStateException> { app.flip(OTHER) }
        assertTrue(made!!.isReleased)
        assertFalse(outer.isReleased, "kept: the composition from before is put back")

        // and the application's own release
        app.release()
        assertTrue(outer.isReleased)
    }

    @Test
    fun aPresenterBeingReleased_findsTheNewCompositionWhole_inTheApplication() = runTest {
        val app = App()
        assertTrue(app.flip(INNER))

        // the parent stays: while the child is released, the application already has the new map, parent included
        assertTrue(app.flip(OUTER))
        assertEquals(listOf("life-outer"), app.seenAtRelease["inner"])

        // another branch: the one released finds only the new composition, not its sibling left out with it
        assertTrue(app.flip(OTHER))
        assertEquals(listOf("life-other"), app.seenAtRelease["outer"])
    }
}
