package br.com.wdc.framework.cube

import br.com.wdc.framework.commons.log.Log
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Confirmations and alerts: one at a time, answered in a turn of their own, gone with the presenter that asked. */
class DialogsTest {

    class RootScope : Scope() {
        var content: Scope? by prop(null)
        var dialog: Scope? by keptProp(null)
    }

    private class App : CubeApplication(listOf(ROOT, PAGE, OTHER)) {
        val scope = RootScope()

        /** Whether putting a dialog on the screen fails. */
        var showFails = false

        val dialogs = Dialogs<String>(this) {
            if (showFails) throw IllegalStateException("show failed")
            scope.dialog = it
        }

        /** Run by the page at the start of its applyParameters. */
        var onApply: (Page) -> Unit = {}
        var pageFails = false

        val alerts = mutableListOf<String?>()

        override fun alertUnexpectedError(logger: Log, message: String, e: Throwable) {
            alerts += e.message
        }
    }

    private class Page(app: App) : AbstractCubePresenter<App, EmptyScope>(app, EmptyScope()) {
        val answers = mutableListOf<String>()

        override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
            app.onApply(this)
            if (app.pageFails) throw IllegalStateException("page failed")
            app.scope.content = scope
            return true
        }

        suspend fun ask(question: String, then: suspend (Boolean) -> Unit = { answers += "$question=$it" }) =
            app.runAction { app.dialogs.confirm(this, question, answer = then) }

        suspend fun tell(notice: String) =
            app.runAction { app.dialogs.alert(this, AlertSeverity.WARNING, notice) { answers += "$notice closed" } }
    }

    private class Other(app: App) : AbstractCubePresenter<App, EmptyScope>(app, EmptyScope()) {
        override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
            app.scope.content = scope
            return true
        }
    }

    private companion object {
        val ROOT = CubeTreePlace.root("dialogs") { app: App -> TestRoot(app, app.scope) }
        val PAGE = ROOT.child("dialogs-page") { app: App -> Page(app) }
        val OTHER = ROOT.child("dialogs-other") { app: App -> Other(app) }
    }

    private val App.page: Page get() = getPresenter(PAGE.id) as Page

    private suspend fun appAtThePage(): App = App().also { assertTrue(it.flip(PAGE)) }

    private val App.confirmShown: ConfirmScope<*> get() = assertIs<ConfirmScope<*>>(scope.dialog)

    @Test
    fun aConfirmation_isShown_andItsAnswerReachesThePresenter_afterItLeftTheScreen() = runTest {
        val app = appAtThePage()
        var shownWhenAnswered: Scope? = app.scope
        app.page.ask("remove?") { yes -> shownWhenAnswered = app.scope.dialog; app.page.answers += "remove?=$yes" }

        assertEquals("remove?", app.confirmShown.message)
        assertNull(app.confirmShown.title)
        app.confirmShown.onYes()

        assertEquals(listOf("remove?=true"), app.page.answers)
        assertNull(shownWhenAnswered, "the dialog left the screen before the answer")
        assertNull(app.scope.dialog)
    }

    @Test
    fun dialogsWaitInTheOrderTheyWereAskedFor() = runTest {
        val app = appAtThePage()
        app.page.ask("first?")
        app.page.tell("second")
        app.page.ask("third?")

        assertEquals("first?", app.confirmShown.message)
        app.confirmShown.onNo()
        val alert = assertIs<AlertScope<*>>(app.scope.dialog)
        assertEquals("second", alert.message)
        assertEquals(AlertSeverity.WARNING, alert.severity)
        alert.onClose()
        assertEquals("third?", app.confirmShown.message)
        app.confirmShown.onYes()

        assertEquals(listOf("first?=false", "second closed", "third?=true"), app.page.answers)
        assertNull(app.scope.dialog)
        assertEquals(0, app.dialogs.size)
    }

    @Test
    fun anAnswerThatComesTwice_countsOnce_andAnAnswerToADialogNoLongerShown_isIgnored() = runTest {
        val app = appAtThePage()
        app.page.ask("first?")
        app.page.ask("second?")
        val first = app.confirmShown

        first.onYes()
        first.onNo()

        assertEquals(listOf("first?=true"), app.page.answers)
        assertEquals("second?", app.confirmShown.message)
    }

    @Test
    fun anAnswerMayAskAgain_andItsQuestionWaitsBehindTheOthers() = runTest {
        val app = appAtThePage()
        app.page.ask("sure?") { yes -> if (yes) app.page.ask("really sure?") }
        app.page.tell("meanwhile")

        app.confirmShown.onYes()
        assertIs<AlertScope<*>>(app.scope.dialog).onClose()
        assertEquals("really sure?", app.confirmShown.message)
    }

    @Test
    fun aPresenterReleased_takesItsDialogsAwayUnanswered() = runTest {
        val app = appAtThePage()
        app.page.ask("first?")
        app.page.ask("second?")
        val page = app.page

        assertTrue(app.flip(OTHER))

        assertNull(app.scope.dialog)
        assertEquals(0, app.dialogs.size)
        assertEquals(emptyList(), page.answers)
    }

    @Test
    fun aNavigationAccepted_takesAwayTheDialogsAskedBeforeIt_evenWhenTheirPresenterStays() = runTest {
        val app = appAtThePage()
        val page = app.page
        page.ask("first?")
        page.tell("second")

        assertTrue(app.flip(PAGE))

        assertSame(page, app.page, "the same presenter stays")
        assertNull(app.scope.dialog)
        assertEquals(0, app.dialogs.size)
        assertEquals(emptyList(), page.answers)
    }

    @Test
    fun aFailureOfTheAnswer_reachesTheActionFailureOfThePresenterThatAsked() = runTest {
        val app = appAtThePage()
        app.page.ask("break?") { throw IllegalArgumentException("broken answer") }

        app.confirmShown.onYes()

        assertEquals(listOf<String?>("broken answer"), app.alerts)
        assertNull(app.scope.dialog)
    }

    @Test
    fun aDialogThatCannotComeUp_isTheApplicationsUnexpectedError_emptiesTheQueue_andTheAnswerStillArrives() = runTest {
        val app = appAtThePage()
        app.page.ask("first?")
        app.page.ask("second?")
        app.showFails = true

        app.confirmShown.onYes()

        assertEquals(listOf<String?>("show failed"), app.alerts)
        assertEquals(listOf("first?=true"), app.page.answers)
        // the queue starts again: the next question is the one on screen
        app.showFails = false
        app.page.ask("third?")
        app.confirmShown.onNo()
        assertEquals(listOf("first?=true", "third?=false"), app.page.answers)
    }

    @Test
    fun aDialogAskedInsideANavigation_comesOnceItIsAccepted_andAFailedOneAsksNothing() = runTest {
        val app = App()
        app.onApply = { page -> app.dialogs.alert(page, AlertSeverity.INFO, "welcome") }
        app.pageFails = true

        assertFailsWith<IllegalStateException> { app.flip(PAGE) }
        assertNull(app.scope.dialog)
        assertEquals(0, app.dialogs.size)

        app.pageFails = false
        assertTrue(app.flip(PAGE))
        assertEquals("welcome", assertIs<AlertScope<*>>(app.scope.dialog).message)
    }

    @Test
    fun aRemoteView_answersByItsEventCodes() = runTest {
        val app = appAtThePage()
        app.page.ask("first?")
        app.page.tell("second")

        app.confirmShown.dispatch(2, emptyMap())
        val alert = assertIs<AlertScope<*>>(app.scope.dialog)
        alert.dispatch(1, emptyMap())

        assertEquals(listOf("first?=false", "second closed"), app.page.answers)
        assertSame(null, app.scope.dialog)
    }
}
