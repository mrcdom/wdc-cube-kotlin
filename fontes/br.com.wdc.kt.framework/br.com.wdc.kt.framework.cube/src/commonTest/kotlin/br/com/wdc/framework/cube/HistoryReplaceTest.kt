package br.com.wdc.framework.cube

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The application marks the next address it publishes to take the place of the current history entry (ADR 0132), or
 * of the entries back to where a place began (ADR 0144), and what a host reads of it.
 */
class HistoryReplaceTest {

    class RootScope : Scope() {
        var content: Scope? by prop(null)
    }

    private class App : CubeApplication(listOf(ROOT, FORM, RECORD, PAGE, DIALOG)) {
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
        val PAGE = RECORD.child("history-page") { app: App -> Shown(app) }
        val DIALOG = PAGE.child("history-dialog") { app: App -> Shown(app) }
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

    @Test
    fun upToAPlace_namesItAndThePlacesUnderIt_once() {
        val app = App()
        app.replaceHistoryEntries(RECORD)
        val replace = app.takeHistoryReplacement()
        assertSame(RECORD, replace?.upTo)
        assertEquals(setOf("history-record", "history-page", "history-dialog"), replace?.placesUnder)
        assertNull(app.takeHistoryReplacement(), "taken once")
    }

    @Test
    fun theCurrentEntryAlone_namesNoPlace_andTheBooleanReadsIt() {
        val app = App()
        app.replaceHistoryEntry()
        assertSame(HistoryReplace.CURRENT, app.takeHistoryReplacement())

        app.replaceHistoryEntries(RECORD)
        assertTrue(app.takeHistoryReplace())
        assertFalse(app.takeHistoryReplace())
    }

    @Test
    fun flipReplacingUpToAPlace_marksTheAddressItPublishes() = runTest {
        val app = App()
        assertTrue(Keys(app, DIALOG).flip())
        assertTrue(Keys(app, FORM).flipReplacing(RECORD))
        assertEquals(listOf(false, true), app.published)
    }

    @Test
    fun aPlaceTheApplicationDoesNotList_isRefused() {
        val app = App()
        val stranger = CubeTreePlace.root("history-stranger") { a: App -> Shown(a) }
        assertFailsWith<IllegalArgumentException> { app.replaceHistoryEntries(stranger) }
    }

    @Test
    fun theEntriesBefore_underThePlace_areThoseAtTheEndOfTheTrail() {
        val replace = HistoryReplace(RECORD, setOf("record", "page", "dialog"))
        assertTrue(replace.covers("page?id=7&sign=x"))
        assertTrue(replace.covers("record"))
        assertFalse(replace.covers("list?id=7"))
        assertEquals(2, replace.entriesBefore(listOf("record?id=6", "list", "record?id=7", "page?id=7")))
        assertEquals(0, replace.entriesBefore(listOf("record?id=7", "list")))
        assertEquals(0, HistoryReplace.CURRENT.entriesBefore(listOf("record?id=7")))
    }
}
