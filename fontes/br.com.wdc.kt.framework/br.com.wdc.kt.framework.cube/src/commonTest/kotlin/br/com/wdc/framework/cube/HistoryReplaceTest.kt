package br.com.wdc.framework.cube

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The application marks the next address it publishes to take the place of the current history entry (ADR 0132). */
class HistoryReplaceTest {

    class RootScope : Scope() {
        var content: Scope? by prop(null)
    }

    private class App : CubeApplication(listOf(ROOT, FORM, RECORD)) {
        val scope = RootScope()

        /** What each publication took: whether it replaces the entry. */
        val published = mutableListOf<Boolean>()

        override fun updateHistory() {
            published += takeHistoryReplace()
        }
    }

    private class Shown(app: App) : AbstractCubePresenter<App, EmptyScope>(app, EmptyScope()) {
        override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
            app.scope.content = scope
            return true
        }
    }

    private class Keys(app: App, place: CubeTreePlace) : CubeKeys<App>(app, null, place)

    private companion object {
        val ROOT = CubeTreePlace.root("history") { app: App -> TestRoot(app, app.scope) }
        val FORM = ROOT.child("history-form") { app: App -> Shown(app) }
        val RECORD = ROOT.child("history-record") { app: App -> Shown(app) }
    }

    @Test
    fun flipReplacing_marksTheAddressItPublishes_andTheNextOneGoesWithoutIt() = runTest {
        val app = App()
        assertTrue(Keys(app, FORM).flip())
        assertTrue(Keys(app, RECORD).flipReplacing())
        assertTrue(Keys(app, FORM).flip())
        assertEquals(listOf(false, true, false), app.published)
    }

    @Test
    fun aMarkSetInAnAction_isTakenByTheAddressThatActionPublishes() = runTest {
        val app = App()
        assertTrue(Keys(app, FORM).flip())
        app.runAction {
            app.replaceHistoryEntry() // a tab switched: only a parameter changes
            app.updateHistory() // as the action's end publishes it
        }
        app.runAction { app.updateHistory() }
        assertEquals(listOf(false, true, false), app.published)
    }

    @Test
    fun takeHistoryReplace_forgetsTheMark() {
        val app = App()
        app.replaceHistoryEntry()
        assertTrue(app.takeHistoryReplace())
        assertEquals(false, app.takeHistoryReplace())
    }
}
