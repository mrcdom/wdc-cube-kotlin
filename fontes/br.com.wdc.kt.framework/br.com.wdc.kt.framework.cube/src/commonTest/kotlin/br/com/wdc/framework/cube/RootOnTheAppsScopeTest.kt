package br.com.wdc.framework.cube

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * A root presenter on a scope the application keeps: the scope outlives the presenter, so a first navigation that
 * fails, which releases the root presenter it made, leaves the scope free for the next one — the events the
 * released presenter bound are unbound with it.
 */
class RootOnTheAppsScopeTest {

    class FrameScope : Scope() {
        val onClick = event(1)
    }

    private class Root(app: App) : AbstractCubePresenter<App, FrameScope>(app, app.frame) {
        private val number = ++app.made

        init {
            scope.onClick.bind { app.clicks += "root $number" }
        }

        override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
            if (app.failing) throw IllegalStateException("the first navigation failed")
            return true
        }
    }

    private class App : CubeApplication(listOf(ROOT)) {
        val frame = FrameScope()
        var failing = true
        var made = 0
        val clicks = mutableListOf<String>()
    }

    private companion object {
        val ROOT = CubeTreePlace.root("frame") { app: App -> Root(app) }
    }

    @Test
    fun aFailedFirstNavigation_leavesTheAppsScopeToTheNextRootPresenter() = runTest {
        val app = App()
        assertFailsWith<IllegalStateException> { app.flip(app.rootPlace) }

        app.failing = false
        assertTrue(app.flip(app.rootPlace), "the second root presenter binds the same event")
        assertEquals(2, app.made)

        app.frame.dispatch(1, emptyMap())
        assertEquals(listOf("root 2"), app.clicks, "the event goes to the live root presenter, not the released one")
    }
}
