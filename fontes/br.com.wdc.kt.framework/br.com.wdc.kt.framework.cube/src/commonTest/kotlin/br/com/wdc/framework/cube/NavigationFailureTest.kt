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
 * What a navigation that fails leaves behind: the application where it was, nothing it created alive, and the way
 * free for the next navigation — also when a presenter, being put back, no longer accepts where the application was.
 */
class NavigationFailureTest {

    private class App : CubeApplication(listOf(GUARD, INSIDE, BROKEN, OUTSIDE, LOOP, DETOUR)) {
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

        val place: String? get() = newIntent().place?.placeName
    }

    private class Guard(app: App) : AbstractCubePresenter<App>(app) {
        override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
            if (app.locked) {
                app.log += "guard sends outside: ${app.flip(place = app.wayOut, intent = intent)}"
                return false
            }
            return true
        }

        override fun release() {
            app.log += "guard released"
        }
    }

    private class Plain(app: App, private val name: String) : AbstractCubePresenter<App>(app) {
        override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
            when (name) {
                "broken" -> {
                    if (app.breakingLocks) app.locked = true
                    throw app.breakage
                }
                "outside" -> if (app.outsideFails) throw IllegalStateException("outside failed")
                "loop" -> app.flip(place = LOOP, intent = intent)
                "detour" -> {
                    app.flip(place = OUTSIDE, intent = intent)
                    return false
                }
            }
            return true
        }

        override fun release() {
            app.log += "$name released"
        }
    }

    private companion object {
        val GUARD = CubeTreePlace.ROOT.child("failure-guard") { app: App -> Guard(app) }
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
        val OUTSIDE = CubeTreePlace.ROOT.child("failure-outside") { app: App ->
            Plain(
                app = app,
                name = "outside",
            )
        }
        val LOOP = CubeTreePlace.ROOT.child("failure-loop") { app: App ->
            Plain(
                app = app,
                name = "loop",
            )
        }
        val DETOUR = CubeTreePlace.ROOT.child("failure-detour") { app: App ->
            Plain(
                app = app,
                name = "detour",
            )
        }
    }

    @Test
    fun aGuardThatRedirectsWhileBeingPutBack_goesThereOnceTheFailedNavigationIsOver() = runTest {
        val app = App()
        assertTrue(app.flip(INSIDE))
        app.breakingLocks = true

        val failure = withTimeout(2000) { assertFailsWith<IllegalStateException> { app.flip(BROKEN) } }

        assertEquals("broken failed", failure.message)
        assertEquals(
            listOf(
                // put back, the guard asks for the outside and is told to wait
                "guard sends outside: false",
                "broken released",
                // the failed navigation over, the application goes where the guard asked
                "inside released",
                "guard released",
            ),
            app.log,
        )
        assertEquals("failure-outside", app.place)
        assertNotNull(app.getPresenter(OUTSIDE.id))
        assertNull(app.getPresenter(GUARD.id))

        // and the next navigation finds the way free
        app.locked = false
        app.breakingLocks = false
        assertTrue(withTimeout(2000) { app.flip(INSIDE) })
    }

    @Test
    fun whenTheNavigationAskedForWhilePuttingBackFailsToo_bothEnd_andTheFirstFailureIsTheOneThrown() = runTest {
        val app = App()
        assertTrue(app.flip(INSIDE))
        app.breakingLocks = true
        app.outsideFails = true

        val failure = withTimeout(2000) { assertFailsWith<IllegalStateException> { app.flip(BROKEN) } }

        assertEquals("broken failed", failure.message)
        assertEquals(listOf("outside failed"), failure.suppressedExceptions.map { it.message })
        // the second failure put the guard back once more; what it asked for then was not tried again
        assertEquals(
            listOf(
                "guard sends outside: false",
                "broken released",
                "guard sends outside: false",
                "outside released",
            ),
            app.log,
        )
        assertEquals("failure-inside", app.place)
        assertNotNull(app.getPresenter(INSIDE.id))

        app.outsideFails = false
        assertTrue(withTimeout(2000) { app.flip(OUTSIDE) })
    }

    @Test
    fun whenTheNavigationAskedForWhilePuttingBackFailsAfterARedirect_itIsNotTriedOverAndOver() = runTest {
        val app = App()
        assertTrue(app.flip(INSIDE))
        app.breakingLocks = true
        app.outsideFails = true
        // the way out redirects before it fails: the redirect is the same second try, not a first one
        app.wayOut = DETOUR

        val failure = withTimeout(2000) { assertFailsWith<IllegalStateException> { app.flip(BROKEN) } }

        assertEquals("broken failed", failure.message)
        assertEquals(2, app.log.count { it == "guard sends outside: false" }, "asked once per failure, tried once")
        assertEquals("failure-inside", app.place)
        assertNull(app.getPresenter(OUTSIDE.id))
        assertNull(app.getPresenter(DETOUR.id))

        app.outsideFails = false
        app.wayOut = OUTSIDE
        assertTrue(withTimeout(2000) { app.flip(OUTSIDE) })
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
        assertNull(app.getPresenter(LOOP.id))
        assertFalse(app.locked)
        assertTrue(withTimeout(1000) { app.flip(OUTSIDE) })
    }
}
