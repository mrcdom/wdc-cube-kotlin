package br.com.wdc.framework.cube.test

import br.com.wdc.framework.cube.UndoProbe
import br.com.wdc.framework.cube.test.TestHostTest.NoteKeys
import br.com.wdc.framework.cube.test.TestHostTest.NotesApp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest

/** An undo probe, which is the JVM's, changes nothing in what a [TestHost] records. */
class HistoryUnderAProbeTest {

    @Test
    fun theHistoryUnderAnUndoProbe_isTheSameAsWithoutIt() = runTest {
        val probed = NotesApp().also { UndoProbe.install(it) }

        assertEquals(travel(NotesApp()), travel(probed))
    }

    @Test
    fun theHistoryUnderAnUndoProbe_isTheSame_whenTheNavigationRunsAnAction() = runTest {
        val plain = NotesApp().apply { actsWhileArriving = true }
        val probed = NotesApp().apply { actsWhileArriving = true }.also { UndoProbe.install(it) }

        assertEquals(travel(plain), travel(probed))
    }

    @Test
    fun theHistoryUnderAnUndoProbe_isTheSame_whenAnActionInsideTheNavigationRedirectsIt() = runTest {
        val plain = NotesApp().apply { redirectsFrom = 2L }
        val probed = NotesApp().apply { redirectsFrom = 2L }.also { UndoProbe.install(it) }

        assertEquals(travel(plain), travel(probed))
    }

    /** Opens notes, goes back, and deletes one from a dialog: what each publication did, then the entries. */
    private suspend fun travel(app: NotesApp): List<Any> {
        app.host.startAt("notes")
        for (id in 1L..3L) NoteKeys(app).apply { noteId = id }.flip()
        app.host.back()
        app.note!!.onDeleteEveryNoteEntry()
        TestDialogs.answer(app.dialogs, true)
        NoteKeys(app).apply { noteId = 4L }.flip()
        app.note!!.onDelete()
        TestDialogs.answer(app.dialogs, true)
        NoteKeys(app).apply { noteId = 5L }.flip()
        NoteKeys(app).apply { noteId = 6L }.flipReplacing()
        val history = app.host.history()
        return listOf(history.changes, history.entries, history.currentIndex)
    }
}
