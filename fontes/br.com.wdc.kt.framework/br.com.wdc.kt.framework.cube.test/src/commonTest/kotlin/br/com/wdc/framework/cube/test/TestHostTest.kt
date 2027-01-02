package br.com.wdc.framework.cube.test

import br.com.wdc.framework.cube.AbstractCubePresenter
import br.com.wdc.framework.cube.ChosenFile
import br.com.wdc.framework.cube.CubeApplication
import br.com.wdc.framework.cube.CubeIntent
import br.com.wdc.framework.cube.CubeKeys
import br.com.wdc.framework.cube.CubePlace
import br.com.wdc.framework.cube.Dialogs
import br.com.wdc.framework.cube.Scope
import br.com.wdc.framework.cube.test.TestHistory.Change
import br.com.wdc.framework.cube.test.TestHistory.Step
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest

/** A notes application, outside the framework, tested with no mock application of its own. */
class TestHostTest {

    class NotesScope : Scope() {
        var shown: String? by prop(null)
        var content: Scope? by prop(null)
    }

    class NoteScope : Scope() {
        var id: Long? by prop(null)
        var text: String? by prop(null)
        var title: String? by prop(null)

        /** Anything, for what no client can be sent. */
        var extra: Any? by prop(null)
    }

    internal class NotesPresenter(app: NotesApp) : AbstractCubePresenter<NotesApp, NotesScope>(app, NotesScope()) {
        init {
            app.notes = this
        }
    }

    internal class NotePresenter(app: NotesApp) : AbstractCubePresenter<NotesApp, NoteScope>(app, NoteScope()) {

        private val load = delivery<String> { scope.text = it }

        private val title = delivery<String> { scope.title = it }

        init {
            app.note = this
        }

        override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
            if (app.actsWhileArriving) onNothing()
            val id = NoteKeys(app, intent).noteId
            scope.id = id
            load.start { "note $id" }
            title.start { "title $id" }
            if (app.actsWhileArriving) onNothing()
            if (app.failsToArrive) throw IllegalStateException("the navigation failed")
            if (id == app.redirectsFrom) onGoToTheNext()
            return true
        }

        override fun publishParameters(intent: CubeIntent) {
            NoteKeys(app, intent).noteId = scope.id
        }

        val onKeepThePresenter = action { scope.extra = listOf(this) }

        private val keep = delivery<String> { scope.extra = listOf(this) }

        private val broken = delivery<String> { throw AssertionError("the answer broke: $it") }

        /** The answer waits for the turn of the action that starts the load. */
        val onLoadWhatCannotBeShown = action { keep.start { "x" } }

        /** What a load waits for, outside any action. */
        val gate = CompletableDeferred<Unit>()

        val onLoadBehindAGate = action {
            keep.start {
                gate.await()
                "x"
            }
        }

        val onAsk = action { app.await(app.asked) }

        val onLoadWhatBreaks = action { broken.start { "x" } }

        val onLoadTwoAndTheFirstBreaks = action {
            broken.start { "x" }
            load.start { "the second" }
        }

        private val reporting = delivery<String> { scope.text = it }
            .reporting<Int> { throw AssertionError("the report broke: $it") }

        val onLoadWhoseReportBreaks = action {
            reporting.start { progress ->
                progress.report(1)
                "done"
            }
        }

        private val refused = delivery<String> { error("refused") }

        override fun onActionFailure(e: Exception) = throw IllegalStateException("not handled", e)

        /** The answer's failure gets past its guard as an exception, which the guard of this action would catch. */
        val onLoadWhatIsRefusedAndAsk = action {
            refused.start { "x" }
            app.await(app.asked)
        }

        /** Another action comes, and waits for the turn, before the load is started. */
        val onLoadWhatBreaksAfter = actionOf<() -> Unit> { another ->
            another()
            broken.start { "x" }
        }

        val onNothing = action {}

        private val onGoToTheNext = action { NoteKeys(app).apply { noteId = scope.id!! + 1 }.flip() }

        val onLoadWhatBreaksAndFail = action {
            broken.start { "x" }
            throw NotImplementedError("the action broke")
        }

        val onLoadWhatBreaksAndAsk = action {
            broken.start { "x" }
            app.await(app.asked)
        }

        fun onDelete() {
            app.dialogs.confirm(this, "Delete it?") { yes -> if (yes) NotesKeys(app).flipReplacing() }
        }

        fun onDeleteEveryNoteEntry() {
            app.dialogs.confirm(this, "Delete it?") { yes -> if (yes) NotesKeys(app).flipReplacing(NOTE) }
        }

        fun onReadFile(file: ChosenFile) {
            val read = app.clientFile(file, 100)
            load.start { read().decodeToString() }
        }
    }

    internal class NotesKeys(app: NotesApp) : CubeKeys<NotesApp>(app, null, NOTES)

    internal class NoteKeys(app: NotesApp, intent: CubeIntent? = null) : CubeKeys<NotesApp>(app, intent, NOTE) {
        var noteId: Long?
            get() = intent.getParameterAsLong("nt-id")
            set(value) = intent.setParameter("nt-id", value)
    }

    internal class NotesApp : CubeApplication(listOf(NOTES, NOTE)) {
        val host = TestHost(this, decipher = { it.reversed() })
        val dialogs = Dialogs<String>(this) {}
        var note: NotePresenter? = null
        var notes: NotesPresenter? = null

        /** The note runs actions of its own inside `applyParameters`. */
        var actsWhileArriving = false
        var failsToArrive = false

        /** The note that leads to the next one, in an action of its own inside `applyParameters`. */
        var redirectsFrom: Long? = null

        /** What an action waits for, letting the others run. */
        val asked = CompletableDeferred<Unit>()

        init {
            useHost(host)
        }
    }

    internal companion object {
        val NOTES = CubePlace.root("notes") { app: NotesApp -> NotesPresenter(app) }
        val NOTE = NOTES.child("note") { app: NotesApp -> NotePresenter(app) }

        fun noteAddress(id: Long): String {
            val intent = CubeIntent()
            intent.place = NOTE
            NoteKeys(NotesApp(), intent).noteId = id
            return intent.toString()
        }
    }

    @Test
    fun startedAtAnAddress_theApplicationIsThere_andTheHistoryHasThatEntry() = runTest {
        val app = NotesApp()

        app.host.startAt(noteAddress(3))

        assertEquals("note 3", app.note?.scope?.text)
        assertEquals(listOf(noteAddress(3)), app.host.history().entries)
        assertEquals(emptyList(), app.host.history().changes, "nothing was published but the start")
    }

    @Test
    fun anActionInsideANavigation_publishesNothing_theNavigationDoes() = runTest {
        val app = NotesApp()
        app.actsWhileArriving = true
        app.host.startAt(noteAddress(1))
        NoteKeys(app).apply { noteId = 2L }.flip()
        NoteKeys(app).apply { noteId = 3L }.flipReplacing()

        assertEquals(
            listOf(Change(Step.PUSH, noteAddress(2)), Change(Step.REPLACE, noteAddress(3))),
            app.host.history().changes,
        )
    }

    @Test
    fun anActionInsideANavigationThatFails_leavesNothingInTheHistory() = runTest {
        val app = NotesApp()
        app.host.startAt(noteAddress(1))
        app.actsWhileArriving = true
        app.failsToArrive = true

        assertFailsWith<IllegalStateException> { NoteKeys(app).apply { noteId = 2L }.flip() }

        assertEquals(listOf(noteAddress(1)), app.host.history().entries)
        assertEquals(emptyList(), app.host.history().changes)
    }

    @Test
    fun eachNavigation_isAnEntry_andBackGoesToTheOneBefore() = runTest {
        val app = NotesApp()
        app.host.startAt("notes")

        NoteKeys(app).apply { noteId = 1L }.flip()
        NoteKeys(app).apply { noteId = 2L }.flip()
        app.host.back()

        assertEquals("note 1", app.note?.scope?.text)
        assertEquals(noteAddress(1), app.host.history().current)
        assertEquals(
            listOf(Change(Step.PUSH, noteAddress(1)), Change(Step.PUSH, noteAddress(2)), Change(Step.BACK, noteAddress(1))),
            app.host.history().changes,
        )
    }

    @Test
    fun aNavigationThatReplaces_toTheEntryBefore_goesBackToIt() = runTest {
        val app = NotesApp()
        app.host.startAt("notes")
        NoteKeys(app).apply { noteId = 1L }.flip()

        app.note!!.onDelete()
        TestDialogs.answer(app.dialogs, true)

        assertEquals("notes", app.host.history().current)
        assertEquals(listOf("notes", noteAddress(1)), app.host.history().entries)
        assertEquals(Change(Step.BACK, "notes"), app.host.history().changes[1])
    }

    @Test
    fun aNavigationThatReplacesUpToAPlace_takesThePlaceOfItsEntries_andGoesBackToTheEntryBeforeThem() = runTest {
        val app = NotesApp()
        app.host.startAt("notes")
        NoteKeys(app).apply { noteId = 1L }.flip()
        NoteKeys(app).apply { noteId = 2L }.flip()

        app.note!!.onDeleteEveryNoteEntry()
        TestDialogs.answer(app.dialogs, true)

        assertEquals("notes", app.host.history().current)
        assertEquals(0, app.host.history().currentIndex)
        assertEquals(listOf("notes", noteAddress(1), noteAddress(2)), app.host.history().entries)
    }

    @Test
    fun aScopeThatCouldNotGoToAClient_failsTheTestThatShowsIt_namingTheProp() = runTest {
        val app = NotesApp()
        app.host.startAt(noteAddress(3))
        // shown by the root, as a screen's content
        app.notes!!.scope.content = app.note!!.scope

        val failure = assertFailsWith<AssertionError> { app.note!!.onKeepThePresenter() }

        assertEquals(
            "A remote client could not be shown this screen: NoteScope.extra cannot be written: it holds a " +
                "NotePresenter, which is no data",
            failure.message,
        )
    }

    @Test
    fun aScopeThatCouldNotGoToAClient_changedByTheAnswerOfALoad_failsTheActionThatStartedIt() = runTest {
        val app = NotesApp()
        app.host.startAt(noteAddress(3))
        app.notes!!.scope.content = app.note!!.scope

        // the last step of a test: nothing else is asked of the host
        val failure = assertFailsWith<AssertionError> { app.note!!.onLoadWhatCannotBeShown() }

        assertEquals(
            "A remote client could not be shown this screen: NoteScope.extra cannot be written: it holds a " +
                "NotePresenter, which is no data",
            failure.message,
        )
    }

    @Test
    fun anAnswerThatBreaks_failsTheActionThatStartedTheLoad_onlyOnce() = runTest {
        val app = NotesApp()
        app.host.startAt(noteAddress(3))

        val failure = assertFailsWith<AssertionError> { app.note!!.onLoadWhatBreaks() }

        assertEquals("the answer broke: x", failure.message)
        app.host.runAllHeld() // told once: nothing is left for the next call
    }

    @Test
    fun anActionThatFailsToo_isToldWithTheAnswersFailure() = runTest {
        val app = NotesApp()
        app.host.startAt(noteAddress(3))

        val failure = assertFailsWith<AssertionError> { app.note!!.onLoadWhatBreaksAndFail() }

        assertEquals("the answer broke: x", failure.message)
        assertEquals(listOf<String?>("the action broke"), failure.suppressedExceptions.map { it.message })
    }

    @Test
    fun anAnswerThatBreaks_whileTheActionWaits_failsTheAction_andTheTurnIsGivenBack() = runTest {
        val app = NotesApp()
        app.host.startAt(noteAddress(3))

        // the question is never answered: the action fails as soon as it lets the answer run
        val failure = assertFailsWith<AssertionError> { app.note!!.onLoadWhatBreaksAndAsk() }

        assertEquals("the answer broke: x", failure.message)
        assertEquals("free", app.runAction { "free" })
    }

    @Test
    fun anAnswerThatIsRefused_whileTheActionWaits_isNotTakenForAFailureOfTheAction() = runTest {
        val app = NotesApp()
        app.host.startAt(noteAddress(3))

        val failure = assertFailsWith<AssertionError> { app.note!!.onLoadWhatIsRefusedAndAsk() }

        assertEquals("A call off the turn failed: not handled", failure.message)
    }

    @Test
    fun theFirstOfTwoAnswersThatBreaks_failsTheAction_andTheSecondIsApplied() = runTest {
        val app = NotesApp()
        app.host.startAt(noteAddress(3))

        val failure = assertFailsWith<AssertionError> { app.note!!.onLoadTwoAndTheFirstBreaks() }

        assertEquals("the answer broke: x", failure.message)
        assertEquals("the second", app.note!!.scope.text)
    }

    @Test
    fun aReportThatBreaks_failsTheActionThatStartedTheLoad() = runTest {
        val app = NotesApp()
        app.host.startAt(noteAddress(3))

        val failure = assertFailsWith<AssertionError> { app.note!!.onLoadWhoseReportBreaks() }

        assertEquals("the report broke: 1", failure.message)
    }

    @Test
    fun anAnswerBehindAnotherAction_failsThatAction_whichGivesItTheTurn() = runTest {
        val app = NotesApp()
        app.host.startAt(noteAddress(3))
        var behind: Deferred<Throwable?>? = null

        app.note!!.onLoadWhatBreaksAfter {
            behind = async(start = CoroutineStart.UNDISPATCHED) { runCatching { app.note!!.onNothing() }.exceptionOrNull() }
        }

        assertEquals("the answer broke: x", behind!!.await()?.message)
    }

    @Test
    fun anActionRunInACoroutineResumedUnconfined_failsToo() = runTest {
        val app = NotesApp()
        app.host.startAt(noteAddress(3))
        val go = CompletableDeferred<Unit>()

        // the action runs inside the loop of the unconfined coroutines, as the coroutine is resumed
        val failed = async(Dispatchers.Unconfined) {
            go.await()
            runCatching { app.note!!.onLoadWhatBreaks() }.exceptionOrNull()
        }
        launch(Dispatchers.Unconfined) { go.complete(Unit) }

        assertEquals("the answer broke: x", failed.await()?.message)
    }

    @Test
    fun aHeldAnswer_comesWhenTheTestReleasesIt() = runTest {
        val app = NotesApp()
        app.host.startAt("notes")
        app.host.hold()

        NoteKeys(app).apply { noteId = 7L }.flip()
        assertNull(app.note?.scope?.text, "the answer waits")
        assertEquals(2, app.host.heldCount)

        app.host.runAllHeld()

        assertEquals("note 7", app.note?.scope?.text)
    }

    @Test
    fun aHeldCallRunOutOfOrder_leavesTheOthersToRunAllHeld() = runTest {
        val app = NotesApp()
        app.host.startAt("notes")
        app.host.hold()
        NoteKeys(app).apply { noteId = 7L }.flip()

        app.host.runHeldOffTurn(1)
        assertEquals("title 7", app.note?.scope?.title)
        assertNull(app.note?.scope?.text, "the first call still waits")

        app.host.runAllHeld()
        assertEquals("note 7", app.note?.scope?.text)
    }

    @Test
    fun aNavigationThatReplaces_toAnotherAddress_takesTheCurrentEntrysPlace() = runTest {
        val app = NotesApp()
        app.host.startAt("notes")
        NoteKeys(app).apply { noteId = 1L }.flip()

        NoteKeys(app).apply { noteId = 2L }.flipReplacing()

        assertEquals(listOf("notes", noteAddress(2)), app.host.history().entries)
        assertEquals(Change(Step.REPLACE, noteAddress(2)), app.host.history().changes.last())
    }

    @Test
    fun theClientsAddressAndCipher_areTheOnesTheTestGives() {
        val app = NotesApp()
        assertNull(app.clientAddress)

        app.host.withClientAddress("203.0.113.9")

        assertEquals("203.0.113.9", app.clientAddress)
        assertEquals("secret", app.decipherClientValue("terces"))
    }

    @Test
    fun aCallOffTheTurnThatFailsAtOnce_failsItsCaller() = runTest {
        val app = NotesApp()

        assertFailsWith<IllegalStateException> { app.host.startOffTurn { error("the call broke") } }
    }

    @Test
    fun aCallThatFailsWhileAnActionHasTheTurn_failsThatAction() = runTest {
        val app = NotesApp()
        app.host.startAt(noteAddress(3))
        val gate = CompletableDeferred<Unit>()
        app.host.startOffTurn {
            gate.await()
            error("the call broke later")
        }

        val failure = assertFailsWith<AssertionError> { app.runAction { gate.complete(Unit) } }

        assertEquals("A call off the turn failed: the call broke later", failure.message)
    }

    @Test
    fun aDialogNotOnScreen_isAFailureOfTheTest() = runTest {
        val app = NotesApp()
        app.host.startAt("notes")

        assertFailsWith<AssertionError> { TestDialogs.closeAlert(app.dialogs) }
    }

    @Test
    fun aFileKeptOnTheApplication_isRead_andTheClockAndLocaleAreFixed() = runTest {
        val app = NotesApp()
        app.host.startAt(noteAddress(1))

        app.note!!.onReadFile(app.keepClientFile("a.txt", "text/plain", 5) { "hello".encodeToByteArray() })

        assertEquals("hello", app.note?.scope?.text)
        assertEquals(TestHost.NOW, app.clock.now())
        assertEquals("UTC", app.timeZone.id)
        assertEquals(TestHost.LOCALE, app.clientLocale)
    }

    @Test
    fun aViewIsMadeOnce_perScope_byTheFactoryOfItsClass() {
        val views = TestViews<String>().register(NoteScope::class) { "note view ${it.id}" }
        val scope = NoteScope().apply { id = 4L }

        assertEquals("note view 4", views.viewOf(scope))
        scope.id = 5L
        assertEquals("note view 4", views.viewOf(scope), "made once")
        assertNull(views.viewOf(null))
        assertFailsWith<IllegalStateException> { views.viewOf(NotesScope()) }
    }
}
