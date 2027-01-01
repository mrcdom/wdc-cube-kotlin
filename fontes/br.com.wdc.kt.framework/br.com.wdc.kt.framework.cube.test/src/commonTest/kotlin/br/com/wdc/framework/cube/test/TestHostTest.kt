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

    private class NotesPresenter(app: NotesApp) : AbstractCubePresenter<NotesApp, NotesScope>(app, NotesScope()) {
        init {
            app.notes = this
        }
    }

    private class NotePresenter(app: NotesApp) : AbstractCubePresenter<NotesApp, NoteScope>(app, NoteScope()) {

        private val load = delivery<String> { scope.text = it }

        private val title = delivery<String> { scope.title = it }

        init {
            app.note = this
        }

        override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
            val id = NoteKeys(app, intent).noteId
            scope.id = id
            load.start { "note $id" }
            title.start { "title $id" }
            return true
        }

        override fun publishParameters(intent: CubeIntent) {
            NoteKeys(app, intent).noteId = scope.id
        }

        val onKeepThePresenter = action { scope.extra = listOf(this) }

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

    private class NotesKeys(app: NotesApp) : CubeKeys<NotesApp>(app, null, NOTES)

    private class NoteKeys(app: NotesApp, intent: CubeIntent? = null) : CubeKeys<NotesApp>(app, intent, NOTE) {
        var noteId: Long?
            get() = intent.getParameterAsLong("nt-id")
            set(value) = intent.setParameter("nt-id", value)
    }

    private class NotesApp : CubeApplication(listOf(NOTES, NOTE)) {
        val host = TestHost(this, decipher = { it.reversed() })
        val dialogs = Dialogs<String>(this) {}
        var note: NotePresenter? = null
        var notes: NotesPresenter? = null

        init {
            useHost(host)
        }
    }

    private companion object {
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
    fun aCallOffTheTurnThatFails_failsTheTest_atOnceOrAtTheNextCall() = runTest {
        val app = NotesApp()

        assertFailsWith<IllegalStateException> { app.host.startOffTurn { error("the call broke") } }

        val gate = CompletableDeferred<Unit>()
        app.host.startOffTurn {
            gate.await()
            error("the call broke later")
        }
        gate.complete(Unit)
        val later = assertFailsWith<IllegalStateException> { app.host.runAllHeld() }
        assertEquals("the call broke later", later.message)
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
