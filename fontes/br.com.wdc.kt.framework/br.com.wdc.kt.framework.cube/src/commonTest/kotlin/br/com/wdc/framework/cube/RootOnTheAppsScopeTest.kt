package br.com.wdc.framework.cube

import br.com.wdc.framework.cube.frame.ClickLog
import br.com.wdc.framework.cube.frame.FailingFrameRoot
import br.com.wdc.framework.cube.frame.FrameApp
import br.com.wdc.framework.cube.frame.FrameRoot
import br.com.wdc.framework.cube.frame.FrameScope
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

    @Test
    fun aFailedFirstNavigation_leavesTheAppsScopeToTheNextRootPresenter() = runTest {
        val clicks = ClickLog()
        val app = FrameApp(roots = listOf(::FailingFrameRoot, ::FrameRoot), clicks = clicks)
        assertFailsWith<IllegalStateException> { app.flip(app.rootPlace) }

        assertTrue(app.flip(app.rootPlace), "the second root presenter binds the same event")
        assertEquals(2, app.made)

        app.frame.dispatch(FrameScope.CLICK, emptyMap())
        assertEquals(
            listOf("root 2"),
            clicks.received,
            "the event goes to the live root presenter, not the released one",
        )
    }
}
