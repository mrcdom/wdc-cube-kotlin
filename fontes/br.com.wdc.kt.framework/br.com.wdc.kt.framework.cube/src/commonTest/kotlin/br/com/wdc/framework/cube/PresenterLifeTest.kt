package br.com.wdc.framework.cube

import br.com.wdc.framework.cube.life.BrokenComputingStep
import br.com.wdc.framework.cube.life.BrokenReleaseStep
import br.com.wdc.framework.cube.life.FailingStep
import br.com.wdc.framework.cube.life.LifeApp
import br.com.wdc.framework.cube.life.LifeApp.Companion.INNER
import br.com.wdc.framework.cube.life.LifeApp.Companion.OTHER
import br.com.wdc.framework.cube.life.LifeApp.Companion.OUTER
import br.com.wdc.framework.cube.life.StepTrail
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

    @Test
    fun theDerivedFields_areAskedOfEveryLivePresenter_evenWhenOneOfThemFails() = runTest {
        val trail = StepTrail()
        val app = LifeApp(trail, faulty = mapOf("outer" to ::BrokenComputingStep))
        assertTrue(app.flip(INNER))
        trail.log.clear()

        app.commitComputedState()

        assertEquals(setOf("outer computes", "inner computes", "inner computed"), trail.log.toSet())
    }

    @Test
    fun releasingTheApplication_releasesItsPresenters_leavesFirst_evenWhenOneOfThemFails() = runTest {
        val trail = StepTrail()
        val app = LifeApp(trail, faulty = mapOf("inner" to ::BrokenReleaseStep))
        assertTrue(app.flip(INNER))
        trail.log.clear()

        app.release()

        assertEquals(listOf("inner released", "outer released"), trail.log)
        assertNull(app.getPresenter(INNER.id))
        assertNull(app.getPresenter(OUTER.id))
    }

    @Test
    fun aNavigationThatFails_keepsThePresentersThatWereThere_withoutApplyingThemAgain() = runTest {
        val trail = StepTrail()
        val app = LifeApp(trail, faulty = mapOf("other" to ::FailingStep))
        assertTrue(app.flip(INNER))
        trail.log.clear()

        val failure = assertFailsWith<IllegalStateException> { app.flip(OTHER) }

        assertEquals("other failed", failure.message)
        assertEquals(
            listOf(
                // the intent names the target, here the step itself
                "other applied: place=life-other deepest=true",
                // on the way back no presenter is applied again: only what the navigation created is released
                "other released",
            ),
            trail.log,
        )
        assertNotNull(app.getPresenter(OUTER.id))
        assertNotNull(app.getPresenter(INNER.id))
        assertNull(app.getPresenter(OTHER.id))
    }

    @Test
    fun aRequestThatWaitedItsTurn_isTheNavigationInProgress_soTheNextOneWaitsForIt() = runTest {
        val trail = StepTrail()
        val app = LifeApp(trail)
        val outerGate = CompletableDeferred<Unit>()
        val otherGate = CompletableDeferred<Unit>()
        trail.gates["outer"] = outerGate
        trail.gates["other"] = otherGate

        // the first stops in its presenter; the second waits for it
        launch { app.flip(OUTER) }
        runCurrent()
        launch { app.flip(OTHER) }
        runCurrent()
        assertEquals(listOf("outer applied: place=life-outer deepest=true"), trail.log)

        // the first ends: the second takes its turn, and stops in its presenter
        outerGate.complete(Unit)
        runCurrent()
        assertEquals("other applied: place=life-other deepest=true", trail.log.last())
        trail.log.clear()

        val third = async { app.flip(INNER) }
        runCurrent()
        assertEquals(emptyList(), trail.log, "the third does not run alongside the second")

        otherGate.complete(Unit)
        runCurrent()
        assertTrue(third.await())
        assertNotNull(app.getPresenter(INNER.id))
        assertNull(app.getPresenter(OTHER.id))
    }

    @Test
    fun aPresenterLetGo_isReleased_whetherByANavigation_aFailedOne_orTheApplication() = runTest {
        val app = LifeApp(StepTrail(), faulty = mapOf("other" to ::FailingStep))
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
        var made: AbstractPresenter<*, *>? = null
        app.whenPresenterReleased { made = it as AbstractPresenter<*, *> }
        assertFailsWith<IllegalStateException> { app.flip(OTHER) }
        assertTrue(made!!.isReleased)
        assertFalse(outer.isReleased, "kept: the composition from before is put back")

        // and the application's own release
        app.release()
        assertTrue(outer.isReleased)
    }

    @Test
    fun aPresenterBeingReleased_findsTheNewCompositionWhole_inTheApplication() = runTest {
        val trail = StepTrail()
        val app = LifeApp(trail)
        assertTrue(app.flip(INNER))

        // the parent stays: while the child is released, the application already has the new map, parent included
        assertTrue(app.flip(OUTER))
        assertEquals(listOf("life-outer"), trail.seenAtRelease["inner"])

        // another branch: the one released finds only the new composition, not its sibling left out with it
        assertTrue(app.flip(OTHER))
        assertEquals(listOf("life-other"), trail.seenAtRelease["outer"])
    }
}
